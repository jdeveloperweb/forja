#!/usr/bin/env bash
# Forja: sobe tudo (Ollama + modelos + busca na web + Studio) com um comando.
#
#   ./forja.sh up            sobe e mostra os endereços (no PC: só nesta máquina; numa VPS: aberto, com senha)
#   ./forja.sh up --public   força o modo VPS (aberto na rede, com senha)
#   ./forja.sh up --local    força o modo local (só 127.0.0.1, sem senha)
#   ./forja.sh up --domain forja.seusite.com   VPS com HTTPS (o domínio já apontando para o IP)
#   ./forja.sh up --gpu      usa a placa NVIDIA no Ollama
#   ./forja.sh up --port 9090
#   ./forja.sh up --build    constrói a imagem aqui, do código (sem ele: baixa a publicada no ghcr.io)
#   ./forja.sh status       endereços, senha e o que está rodando
#   ./forja.sh logs          acompanha os logs
#   ./forja.sh pull qwen2.5:14b   baixa mais um modelo
#   ./forja.sh password      troca a senha
#   ./forja.sh user add ana --admin   cria um usuário (--papel editor|aprovador|leitor); mostra a senha temporária
#   ./forja.sh user reset ana [--admin]   senha temporária nova (com --admin, volta a ser admin) · user list
#   ./forja.sh crivo coder   roda os testes (evals) do agente; sai com erro se não passar
#   ./forja.sh export        baixa um zip com todos os agentes, fluxos, ferramentas e casos do Crivo
#   ./forja.sh import forja.zip   mostra o que muda e, com --yes, importa (sem --yes só mostra)
#   ./forja.sh add <link>    traz agentes de um link (GitHub, zip, YAML); com --yes, importa
#   ./forja.sh crivo coder qwen2.5:7b qwen2.5:14b   ...em cada modelo
#   ./forja.sh update        baixa a versão nova (imagem e código) e sobe de novo; --build constrói aqui
#   ./forja.sh down          para tudo (agentes, modelos e conversas ficam guardados)
set -euo pipefail
cd "$(dirname "$0")"

B=$'\e[1m'; D=$'\e[2m'; O=$'\e[38;5;208m'; G=$'\e[32m'; R=$'\e[31m'; N=$'\e[0m'
say()  { printf '%s\n' "${O}▲${N} $*"; }
ok()   { printf '%s\n' "${G}✓${N} $*"; }
die()  { printf '%s\n' "${R}✗ $*${N}" >&2; exit 1; }

# ---------- .env ----------
env_get() { grep -E "^$1=" .env 2>/dev/null | tail -1 | cut -d= -f2- || true; }
env_set() {
  if grep -qE "^$1=" .env; then
    local tmp; tmp=$(mktemp); awk -v k="$1" -v v="$2" 'BEGIN{FS=OFS="="} $1==k{print k"="v; next} {print}' .env > "$tmp" && cat "$tmp" > .env && rm -f "$tmp"
  else
    printf '%s=%s\n' "$1" "$2" >> .env
  fi
}
random() { LC_ALL=C tr -dc 'A-Za-z0-9' < /dev/urandom | head -c "${1:-20}" || true; }

# ---------- docker ----------
need_docker() {
  if ! command -v docker >/dev/null 2>&1; then
    [ "$(uname -s)" = "Linux" ] || die "Instale o Docker Desktop (https://docs.docker.com/get-docker/) e rode de novo."
    say "Docker não encontrado: instalando (get.docker.com)…"
    if [ "$(id -u)" -eq 0 ]; then curl -fsSL https://get.docker.com | sh
    elif command -v sudo >/dev/null; then curl -fsSL https://get.docker.com | sudo sh; sudo usermod -aG docker "$USER" || true
    else die "Sem permissão para instalar o Docker. Rode como root."; fi
  fi
  if ! docker info >/dev/null 2>&1; then
    if [ "$(id -u)" -ne 0 ] && command -v sudo >/dev/null && sudo -n docker info >/dev/null 2>&1; then DOCKER="sudo docker"
    else die "O Docker não está respondendo. Abra o Docker Desktop (ou: sudo systemctl start docker) e rode de novo."; fi
  fi
  DOCKER=${DOCKER:-docker}
  $DOCKER compose version >/dev/null 2>&1 || die "Falta o plugin 'docker compose'. Atualize o Docker."
}
compose() {
  local files=(-f docker-compose.yml)
  [ "$(env_get FORJA_GPU)" = "1" ] && files+=(-f docker-compose.gpu.yml)
  local profiles=()
  [ -n "$(env_get FORJA_DOMAIN)" ] && profiles+=(--profile https)
  $DOCKER compose "${files[@]}" "${profiles[@]}" "$@"
}
forja_image() { local i="${FORJA_IMAGE:-$(env_get FORJA_IMAGE)}"; echo "${i:-ghcr.io/jdeveloperweb/forja:latest}"; }
# Sobe a Forja: com a imagem publicada (baixa a mais nova) ou, com build=1 ou se o download
# falhar, construída aqui a partir do código.
start() {
  local build=$1 img; img=$(forja_image)
  if [ -z "$build" ]; then
    say "Baixando a imagem da Forja: ${B}$img${N}"
    if compose pull forja && $DOCKER image inspect "$img" >/dev/null 2>&1; then
      compose up -d --remove-orphans
      return
    fi
    say "Não consegui baixar a imagem: vou construir aqui, a partir do código."
  fi
  say "Construindo e subindo (a primeira vez leva alguns minutos)…"
  compose up -d --build --remove-orphans
}

# ---------- endereços ----------
public_ip() {
  local ip
  ip=$(curl -fs --max-time 4 https://api.ipify.org 2>/dev/null || true)
  [ -n "$ip" ] || ip=$(hostname -I 2>/dev/null | awk '{print $1}')
  echo "${ip:-localhost}"
}
base_url() {
  local url; url=$(env_get FORJA_PUBLIC_URL)
  if [ -n "$url" ]; then echo "${url%/}"; else echo "http://localhost:$(env_get FORJA_PORT)"; fi
}
show() {
  local base pw; base=$(base_url); pw=$(env_get FORJA_PASSWORD)
  echo
  echo "  ${B}${O}Forja no ar${N}"
  echo "  ─────────────────────────────────────────────────────────"
  echo "  Studio (agentes)   ${B}$base/forja/${N}"
  echo "  Criar um agente    $base/forja/#/agent/new"
  echo "  Playground         $base/forja/#/play"
  echo "  Ferramentas        $base/forja/#/tools"
  echo "  Modelos e chaves   $base/forja/#/models"
  echo "  API OpenAI         $base/forja/v1"
  echo "  API Anthropic      $base/forja/anthropic"
  if [ -n "$pw" ]; then
    echo "  Login              usuário: ${B}forja${N}   senha: ${B}$pw${N}"
    echo "  ${D}As APIs usam a mesma senha como chave (Bearer ou x-api-key)${N}"
  else
    echo "  Login              sem senha ${D}(só esta máquina acessa: $(env_get FORJA_BIND))${N}"
  fi
  echo "  ─────────────────────────────────────────────────────────"
  echo "  ${D}./forja.sh logs · ./forja.sh pull <modelo> · ./forja.sh down${N}"
  echo
}

# ---------- comandos ----------
cmd_up() {
  local mode="" gpu="" port="" domain="" build=""
  while [ $# -gt 0 ]; do
    case "$1" in
      --build) build=1 ;;
      --public|--vps) mode=public ;;
      --local) mode=local ;;
      --gpu) gpu=1 ;;
      --port) port="$2"; shift ;;
      --domain) domain="$2"; mode=public; shift ;;
      *) die "Opção desconhecida: $1" ;;
    esac
    shift
  done
  need_docker
  local first=""
  if [ ! -f .env ]; then cp .env.example .env; first=1; fi
  # primeira vez num Linux sem tela (uma VPS): abre na rede, com senha
  if [ -z "$mode" ] && [ -n "$first" ] && [ "$(uname -s)" = "Linux" ] && [ -z "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]; then mode=public; fi
  [ -n "$port" ] && env_set FORJA_PORT "$port"
  [ -n "$(env_get FORJA_PORT)" ] || env_set FORJA_PORT 8080
  [ -n "$gpu" ] && env_set FORJA_GPU 1
  if [ -z "$gpu" ] && [ -n "$first" ] && command -v nvidia-smi >/dev/null 2>&1 && $DOCKER info 2>/dev/null | grep -qi nvidia; then
    env_set FORJA_GPU 1; ok "Placa NVIDIA encontrada: o Ollama vai usá-la."
  fi
  if [ -n "$domain" ]; then
    # o Caddy atende 80/443 com certificado grátis; o Studio fica só por trás dele
    env_set FORJA_DOMAIN "$domain"
    env_set FORJA_BIND 127.0.0.1
    env_set FORJA_PUBLIC_URL "https://$domain"
    [ -n "$(env_get FORJA_PASSWORD)" ] || env_set FORJA_PASSWORD "$(random 20)"
  elif [ "$mode" = public ]; then
    env_set FORJA_BIND 0.0.0.0
    [ -n "$(env_get FORJA_PASSWORD)" ] || env_set FORJA_PASSWORD "$(random 20)"
    [ -n "$(env_get FORJA_PUBLIC_URL)" ] || env_set FORJA_PUBLIC_URL "http://$(public_ip):$(env_get FORJA_PORT)"
  elif [ "$mode" = local ]; then
    env_set FORJA_BIND 127.0.0.1
    env_set FORJA_PUBLIC_URL ""
    env_set FORJA_DOMAIN ""
  fi
  if { [ "$(env_get FORJA_BIND)" != "127.0.0.1" ] || [ -n "$(env_get FORJA_DOMAIN)" ]; } && [ -z "$(env_get FORJA_PASSWORD)" ]; then
    env_set FORJA_PASSWORD "$(random 20)"; say "Aberto na rede sem senha não: criei uma."
  fi
  [ "$(env_get SEARXNG_SECRET)" != "change-me" ] || env_set SEARXNG_SECRET "$(random 40)"

  start "$build"
  say "Baixando os modelos: $(env_get FORJA_MODELS) ${D}(só na primeira vez; ~5 GB)${N}"
  local last="" state
  while :; do
    state=$(compose ps -a models --format '{{.State}}' 2>/dev/null | head -1)
    [ "$state" = "exited" ] && break
    line=$(compose logs --tail 1 models 2>/dev/null | tr '\r' '\n' | grep -v '^\s*$' | tail -1 | sed 's/^models[^|]*| //')
    if [ -n "$line" ] && [ "$line" != "$last" ]; then printf '\r\e[K  %s' "${line:0:100}"; last="$line"; fi
    sleep 2
  done
  echo
  [ "$(compose ps -a models --format '{{.ExitCode}}' | head -1)" = "0" ] || { compose logs --tail 20 models; die "Não consegui baixar os modelos (veja acima)."; }
  ok "Modelos prontos."
  say "Esperando o Studio responder…"
  for _ in $(seq 1 90); do
    if [ "$(compose ps forja --format '{{.Health}}' 2>/dev/null)" = "healthy" ]; then ok "Tudo pronto."; show; return; fi
    sleep 2
  done
  compose logs --tail 40 forja
  die "O Studio não respondeu em 3 minutos (logs acima)."
}

cmd_status() {
  need_docker; [ -f .env ] || die "Ainda não subiu: ./forja.sh up"
  compose ps
  show
}

cmd_password() {
  [ -f .env ] || die "Ainda não subiu: ./forja.sh up"
  need_docker
  local pw="${1:-$(random 20)}"
  env_set FORJA_PASSWORD "$pw"
  compose up -d forja >/dev/null
  ok "Senha nova: ${B}$pw${N}"
}

cmd_pull() {
  [ $# -gt 0 ] || die "Diga o modelo: ./forja.sh pull qwen2.5:14b"
  need_docker
  for m in "$@"; do compose exec ollama ollama pull "$m"; done
  local now; now=$(env_get FORJA_MODELS)
  for m in "$@"; do case " $now " in *" $m "*) ;; *) now="$now $m" ;; esac; done
  env_set FORJA_MODELS "$now"
  ok "Pronto: já aparece no Studio, em Modelos e chaves."
}

# Roda o Crivo de um agente e espera o veredito. Sai com 0 quando passou e 1 quando não:
# use antes de mandar uma mudança para produção (num CI, num hook, à mão).
cmd_crivo() {
  [ $# -gt 0 ] || die "Diga o agente: ./forja.sh crivo coder [modelo…]"
  local agent=$1; shift
  local base pw models="" out code
  base=$(base_url); pw=$(env_get FORJA_PASSWORD)
  for m in "$@"; do models="$models${models:+,}\"$m\""; done
  out=$(mktemp)
  say "Passando ${B}$agent${N} pelo Crivo… ${D}(cada caso é uma execução de verdade: pode levar minutos)${N}"
  local auth=(); [ -n "$pw" ] && auth=(-u "forja:$pw")
  code=$(curl -sS -o "$out" -w '%{http_code}' --max-time 7200 -X POST -H 'Content-Type: application/json' \
    ${auth[@]+"${auth[@]}"} -d "{\"models\":[${models}]}" "$base/forja/api/crivo/$agent/check") \
    || { rm -f "$out"; die "O Studio não respondeu em $base (ele está no ar? ./forja.sh status)"; }
  if command -v python3 >/dev/null 2>&1; then
    python3 - "$out" <<'PY'
import json, sys
r = json.load(open(sys.argv[1], encoding="utf-8"))
for m in r.get("models", []):
    mark = "\u2713" if m.get("ok") else "\u2717"
    print(f"  {mark} {m['model']}: {m['score']} pontos, {m['passed']}/{m['cases']} casos (mínimo {r.get('minScore')})")
    for f in m.get("failures", []):
        print(f"      \u2717 {f['case']}: {'; '.join(f.get('notes') or []) or str(f.get('score'))}")
PY
  else
    cat "$out"; echo
  fi
  rm -f "$out"
  case "$code" in
    200) ok "$agent passou no Crivo." ;;
    422) die "$agent não passou no Crivo." ;;
    *) die "O Crivo respondeu HTTP $code." ;;
  esac
}


cmd_export() {
  local file=${1:-forja-$(date +%F).zip} base; base=$(base_url)
  local auth=() pw; pw=$(env_get FORJA_PASSWORD); [ -n "$pw" ] && auth=(-u "forja:$pw")
  curl -fsS ${auth[@]+"${auth[@]}"} -o "$file" "$base/forja/api/bundle.zip" || die "O Studio não respondeu em $base"
  ok "Exportado: ${B}$file${N} ${D}(chaves e histórico não vão junto)${N}"
}

cmd_import() {
  [ $# -gt 0 ] && [ -f "$1" ] || die "Diga o zip: ./forja.sh import forja.zip [--yes]"
  local file=$1 apply=false base out code; base=$(base_url)
  [ "${2:-}" = "--yes" ] && apply=true
  local auth=() pw; pw=$(env_get FORJA_PASSWORD); [ -n "$pw" ] && auth=(-u "forja:$pw")
  out=$(mktemp)
  code=$(curl -sS -o "$out" -w '%{http_code}' ${auth[@]+"${auth[@]}"} -X POST -H 'Content-Type: application/zip' \
    --data-binary "@$file" "$base/forja/api/bundle?apply=$apply") || { rm -f "$out"; die "O Studio não respondeu em $base"; }
  bundle_report "$out" "$code" "$apply" "./forja.sh import $file --yes"
}

# Traz agentes de um link: repositório ou pasta do GitHub, um zip, ou um YAML/TS solto.
cmd_add() {
  [ $# -gt 0 ] || die "Diga o link: ./forja.sh add https://github.com/jdeveloperweb/forja/tree/main/gallery/erp-support [--yes]"
  local link=$1 apply=false base out code; base=$(base_url)
  case "$link" in https://*) ;; *) die "Só links https://" ;; esac
  case "$link" in *'"'*|*'\'*) die "Link inválido" ;; esac
  [ "${2:-}" = "--yes" ] && apply=true
  local auth=() pw; pw=$(env_get FORJA_PASSWORD); [ -n "$pw" ] && auth=(-u "forja:$pw")
  out=$(mktemp)
  code=$(curl -sS -o "$out" -w '%{http_code}' ${auth[@]+"${auth[@]}"} -X POST -H 'Content-Type: application/json' \
    --data-binary "{\"url\": \"$link\"}" "$base/forja/api/bundle/from-url?apply=$apply") || { rm -f "$out"; die "O Studio não respondeu em $base"; }
  bundle_report "$out" "$code" "$apply" "./forja.sh add $link --yes"
}

# Quem entra no Studio: cria, redefine e lista usuários. Fala com o Studio no ar usando a senha
# mestra do .env (FORJA_PASSWORD), que sempre entra como admin.
cmd_user() {
  local sub=${1:-list}; [ $# -gt 0 ] && shift
  local base pw; base=$(base_url); pw=$(env_get FORJA_PASSWORD)
  local auth=(); [ -n "$pw" ] && auth=(-u "forja:$pw")
  user_call() { # método caminho [json]
    local out code; out=$(mktemp)
    code=$(curl -sS -o "$out" -w '%{http_code}' ${auth[@]+"${auth[@]}"} -X "$1" -H 'Content-Type: application/json' \
      ${3:+--data-binary "$3"} "$base/forja/api$2") || { rm -f "$out"; die "O Studio não respondeu em $base (ele está no ar? ./forja.sh status)"; }
    USER_OUT=$(cat "$out"); rm -f "$out"
    case "$code" in
      2??) ;;
      401) die "O Studio pede login e não há senha mestra no .env: defina uma com ./forja.sh password e rode de novo." ;;
      *) die "O Studio recusou (HTTP $code): $(printf '%s' "$USER_OUT" | sed -n 's/.*"error":"\([^"]*\)".*/\1/p')" ;;
    esac
  }
  show_password() {
    local p; p=$(printf '%s' "$USER_OUT" | sed -n 's/.*"password":"\([^"]*\)".*/\1/p')
    [ -n "$p" ] && echo "  Senha temporária: ${B}$p${N}  ${D}(aparece só agora; no 1º acesso a pessoa escolhe a dela)${N}"
  }
  local name role=""
  case "$sub" in
    add|reset)
      [ $# -gt 0 ] || die "Diga o nome: ./forja.sh user $sub <nome> [--admin]"
      name=$1; shift
      case "$name" in *[!A-Za-z0-9._@-]*|?) die "Nome inválido: use letras, números, ponto, hífen, _ ou @ (2 a 60)" ;; esac
      while [ $# -gt 0 ]; do
        case "$1" in
          --admin) role=admin ;;
          --papel|--role) shift; role=${1:-} ;;
          *) die "Opção desconhecida: $1" ;;
        esac
        shift
      done
      case "$role" in ""|admin|editor|aprovador|approver|leitor|viewer) ;; *) die "Papel desconhecido: $role (admin, editor, aprovador, leitor)" ;; esac
      if [ "$sub" = add ]; then
        user_call POST /users "{\"name\":\"$name\",\"role\":\"${role:-editor}\"}"
        ok "Usuário ${B}$name${N} criado (${role:-editor})."
      else
        [ -n "$role" ] && user_call PUT "/users/$name" "{\"role\":\"$role\",\"active\":true}"
        user_call POST "/users/$name/reset"
        ok "Senha de ${B}$name${N} redefinida${role:+ (agora $role)}."
      fi
      show_password ;;
    list)
      user_call GET /users
      if command -v python3 >/dev/null 2>&1; then
        printf '%s' "$USER_OUT" | python3 -c '
import json, sys
for u in json.load(sys.stdin):
    print("  %-24s %-9s %s" % (u["name"], u["role"], "ativo" if u["active"] else "desativado"))
' || printf '%s\n' "$USER_OUT"
      else
        printf '%s\n' "$USER_OUT"
      fi ;;
    *) die "Use: ./forja.sh user add <nome> [--admin|--papel editor] · user reset <nome> [--admin] · user list" ;;
  esac
}

bundle_report() {
  local out=$1 code=$2 apply=$3 again=$4
  if command -v python3 >/dev/null 2>&1; then
    python3 - "$out" <<'PY'
import json, sys
r = json.load(open(sys.argv[1], encoding="utf-8"))
if "items" not in r:
    print("  " + str(r.get("error", r))); sys.exit(0)
label = {"new": "novo", "changed": "substitui o daqui", "same": "já é igual"}
for i in r["items"]:
    print(f"  {i['path']:<40} " + (f"\u2717 {i['error']}" if i.get("error") else label.get(i["status"], i["status"])))
PY
  else
    cat "$out"; echo
  fi
  local applied; applied=$(grep -o '"applied":[a-z]*' "$out" | cut -d: -f2); rm -f "$out"
  [ "$code" = 200 ] || die "O Studio recusou (HTTP $code)."
  if [ "$applied" = true ]; then ok "Importado. As chaves não vêm junto: cadastre em Modelos e chaves."
  elif [ "$apply" = true ]; then die "Nada foi importado: corrija os arquivos marcados com ✗."
  else say "Isso é só a prévia. Para importar: $again"; fi
}

cmd_update() {
  local build=""
  case "${1:-}" in --build) build=1 ;; "") ;; *) die "Opção desconhecida: $1" ;; esac
  need_docker
  if [ -d ../.git ] || [ -d .git ]; then say "Baixando a versão nova do código…"; git pull --ff-only; fi
  start "$build"
  ok "Atualizado. Seus agentes, ferramentas e conversas continuam lá."
  show
}

case "${1:-help}" in
  up|start) shift; cmd_up "$@" ;;
  down|stop) need_docker; compose down; ok "Parado. Para voltar: ./forja.sh up" ;;
  restart) need_docker; compose restart forja; show ;;
  logs) need_docker; compose logs -f --tail 100 "${2:-forja}" ;;
  status|urls) cmd_status ;;
  password) shift; cmd_password "$@" ;;
  pull) shift; cmd_pull "$@" ;;
  update) shift; cmd_update "$@" ;;
  crivo|test) shift; cmd_crivo "$@" ;;
  export) shift; cmd_export "$@" ;;
  import) shift; cmd_import "$@" ;;
  add) shift; cmd_add "$@" ;;
  user|users) shift; cmd_user "$@" ;;
  *) sed -n '2,23p' "$0" | sed 's/^# \{0,1\}//' ;;
esac
