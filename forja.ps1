# Forja no Windows (Docker Desktop). Use pelo forja.cmd:
#   forja up              sobe tudo e mostra os endereços
#   forja up --gpu        usa a placa NVIDIA no Ollama
#   forja up --port 9090
#   forja up --build      constrói a imagem aqui, do código (sem ele: baixa a publicada no ghcr.io)
#   forja status         endereços e o que está rodando
#   forja logs            acompanha os logs
#   forja pull qwen2.5:14b
#   forja password        troca a senha (ou cria uma)
#   forja update          baixa a versão nova (imagem e código) e sobe de novo; --build constrói aqui
#   forja crivo coder     roda os testes (evals) do agente; sai com erro se não passar
#   forja export          baixa um zip com todos os agentes, fluxos, ferramentas e casos do Crivo
#   forja import forja.zip [--yes]   mostra o que muda; com --yes, importa
#   forja add <link> [--yes]   traz agentes de um link (GitHub, zip, YAML); com --yes, importa
#   forja down            para tudo (agentes, modelos e conversas ficam guardados)
$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

function Say($t) { Write-Host "▲ $t" -ForegroundColor DarkYellow }
function Ok($t) { Write-Host "✓ $t" -ForegroundColor Green }
function Die($t) { Write-Host "✗ $t" -ForegroundColor Red; exit 1 }

function Get-EnvValue($k) {
	if (-not (Test-Path .env)) { return "" }
	$line = Get-Content .env | Where-Object { $_ -match "^$k=" } | Select-Object -Last 1
	if ($line) { return $line.Substring($k.Length + 1) } else { return "" }
}
function Set-EnvValue($k, $v) {
	$lines = @(Get-Content .env)
	$found = $false
	$out = foreach ($l in $lines) { if ($l -match "^$k=") { $found = $true; "$k=$v" } else { $l } }
	if (-not $found) { $out += "$k=$v" }
	[System.IO.File]::WriteAllLines((Join-Path $PSScriptRoot ".env"), [string[]]$out)
}
function New-Secret($n) { -join ((48..57) + (65..90) + (97..122) | Get-Random -Count $n | ForEach-Object { [char]$_ }) }

function Assert-Docker {
	if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Die "Instale o Docker Desktop: https://docs.docker.com/desktop/setup/install/windows-install/" }
	docker info *> $null
	if ($LASTEXITCODE -ne 0) {
		$exe = Join-Path $env:ProgramFiles "Docker\Docker\Docker Desktop.exe"
		if (-not (Test-Path $exe)) { Die "O Docker não está respondendo. Abra o Docker Desktop e rode de novo." }
		Say "Abrindo o Docker Desktop…"
		Start-Process $exe
		for ($i = 0; $i -lt 90; $i++) { Start-Sleep 2; docker info *> $null; if ($LASTEXITCODE -eq 0) { break } }
		if ($LASTEXITCODE -ne 0) { Die "O Docker Desktop não ficou pronto em 3 minutos." }
	}
}
function Invoke-Compose {
	$files = @("-f", "docker-compose.yml")
	if ((Get-EnvValue FORJA_GPU) -eq "1") { $files += @("-f", "docker-compose.gpu.yml") }
	& docker compose @files @args
}
function Get-ForjaImage {
	$img = if ($env:FORJA_IMAGE) { $env:FORJA_IMAGE } else { Get-EnvValue FORJA_IMAGE }
	if ($img) { return $img } else { return "ghcr.io/jdeveloperweb/forja:latest" }
}
# Sobe a Forja: com a imagem publicada (baixa a mais nova) ou, com -Build ou se o download
# falhar, construída aqui a partir do código.
function Start-Services([bool]$Build) {
	if (-not $Build) {
		$img = Get-ForjaImage
		Say "Baixando a imagem da Forja: $img"
		Invoke-Compose pull forja
		$pulled = ($LASTEXITCODE -eq 0)
		if ($pulled) { docker image inspect $img *> $null; $pulled = ($LASTEXITCODE -eq 0) }
		if ($pulled) {
			Invoke-Compose up -d --remove-orphans
			if ($LASTEXITCODE -ne 0) { Die "O docker compose falhou (veja acima)." }
			return
		}
		Say "Não consegui baixar a imagem: vou construir aqui, a partir do código."
	}
	Say "Construindo e subindo (a primeira vez leva alguns minutos)…"
	Invoke-Compose up -d --build --remove-orphans
	if ($LASTEXITCODE -ne 0) { Die "O docker compose falhou (veja acima)." }
}
function Show-Urls {
	$url = Get-EnvValue FORJA_PUBLIC_URL
	$base = if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }
	$pw = Get-EnvValue FORJA_PASSWORD
	Write-Host ""
	Write-Host "  Forja no ar" -ForegroundColor DarkYellow
	Write-Host "  ─────────────────────────────────────────────────────────"
	Write-Host "  Studio (agentes)   $base/forja/" -ForegroundColor White
	Write-Host "  Criar um agente    $base/forja/#/agent/new"
	Write-Host "  Playground         $base/forja/#/play"
	Write-Host "  Ferramentas        $base/forja/#/tools"
	Write-Host "  Modelos e chaves   $base/forja/#/models"
	Write-Host "  API OpenAI         $base/forja/v1"
	Write-Host "  API Anthropic      $base/forja/anthropic"
	if ($pw) { Write-Host "  Login              usuário: forja   senha: $pw" }
	else { Write-Host "  Login              sem senha (só esta máquina acessa)" }
	Write-Host "  ─────────────────────────────────────────────────────────"
	Write-Host ""
}

function Start-Forja($rest) {
	for ($i = 0; $i -lt $rest.Count; $i++) {
		switch ($rest[$i]) {
			"--gpu" { $gpu = $true }
			"--build" { $build = $true }
			"--port" { $port = $rest[$i + 1]; $i++ }
			default { Die "Opção desconhecida: $($rest[$i])" }
		}
	}
	Assert-Docker
	if (-not (Test-Path .env)) { Copy-Item .env.example .env }
	if ($port) { Set-EnvValue FORJA_PORT $port }
	if (-not (Get-EnvValue FORJA_PORT)) { Set-EnvValue FORJA_PORT 8080 }
	if ($gpu) { Set-EnvValue FORJA_GPU 1 }
	if ((Get-EnvValue FORJA_BIND) -ne "127.0.0.1" -and -not (Get-EnvValue FORJA_PASSWORD)) { Set-EnvValue FORJA_PASSWORD (New-Secret 20) }
	if ((Get-EnvValue SEARXNG_SECRET) -eq "change-me") { Set-EnvValue SEARXNG_SECRET (New-Secret 40) }

	Start-Services ([bool]$build)
	Say "Baixando os modelos: $(Get-EnvValue FORJA_MODELS) (só na primeira vez; ~5 GB)"
	$last = ""
	while ($true) {
		$state = (Invoke-Compose ps -a models --format "{{.State}}" 2>$null | Select-Object -First 1)
		if ($state -eq "exited") { break }
		$line = (Invoke-Compose logs --tail 1 models 2>$null | Out-String) -split "[`r`n]" | Where-Object { $_.Trim() } | Select-Object -Last 1
		if ($line -and $line -ne $last) { Write-Host "  $($line -replace '^models[^|]*\| ', '')"; $last = $line }
		Start-Sleep 3
	}
	if ((Invoke-Compose ps -a models --format "{{.ExitCode}}" | Select-Object -First 1) -ne "0") { Invoke-Compose logs --tail 20 models; Die "Não consegui baixar os modelos (veja acima)." }
	Ok "Modelos prontos."
	Say "Esperando o Studio responder…"
	for ($i = 0; $i -lt 90; $i++) {
		if ((Invoke-Compose ps forja --format "{{.Health}}" 2>$null) -eq "healthy") {
			Ok "Tudo pronto."; Show-Urls
			$url = Get-EnvValue FORJA_PUBLIC_URL
			Start-Process ($(if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }) + "/forja/")
			return
		}
		Start-Sleep 2
	}
	Invoke-Compose logs --tail 40 forja
	Die "O Studio não respondeu em 3 minutos (logs acima)."
}

$cmd = if ($args.Count) { $args[0] } else { "help" }
$rest = if ($args.Count -gt 1) { $args[1..($args.Count - 1)] } else { @() }
switch ($cmd) {
	{ $_ -in "up", "start" } { Start-Forja $rest }
	{ $_ -in "down", "stop" } { Assert-Docker; Invoke-Compose down; Ok "Parado. Para voltar: forja up" }
	"restart" { Assert-Docker; Invoke-Compose restart forja; Show-Urls }
	"logs" { Assert-Docker; $svc = if ($rest.Count) { $rest[0] } else { "forja" }; Invoke-Compose logs -f --tail 100 $svc }
	{ $_ -in "status", "urls" } { Assert-Docker; Invoke-Compose ps; Show-Urls }
	"password" {
		if (-not (Test-Path .env)) { Die "Ainda não subiu: forja up" }
		Assert-Docker
		$pw = if ($rest.Count) { $rest[0] } else { New-Secret 20 }
		Set-EnvValue FORJA_PASSWORD $pw; Invoke-Compose up -d forja | Out-Null; Ok "Senha nova: $pw"
	}
	"pull" {
		if (-not $rest.Count) { Die "Diga o modelo: forja pull qwen2.5:14b" }
		Assert-Docker
		foreach ($m in $rest) { Invoke-Compose exec ollama ollama pull $m }
		$now = Get-EnvValue FORJA_MODELS
		foreach ($m in $rest) { if (-not (" $now " -like "* $m *")) { $now = "$now $m" } }
		Set-EnvValue FORJA_MODELS $now; Ok "Pronto: já aparece no Studio, em Modelos e chaves."
	}
	"update" {
		Assert-Docker
		$build = ($rest.Count -and $rest[0] -eq "--build")
		if ($rest.Count -and -not $build) { Die "Opção desconhecida: $($rest[0])" }
		if (Get-Command git -ErrorAction SilentlyContinue) { Say "Baixando a versão nova do código…"; git pull --ff-only }
		Start-Services $build; Ok "Atualizado. Seus agentes continuam lá."; Show-Urls
	}
	"export" {
		$url = Get-EnvValue FORJA_PUBLIC_URL
		$base = if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }
		$headers = @{}; $pw = Get-EnvValue FORJA_PASSWORD
		if ($pw) { $headers.Authorization = "Basic " + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("forja:$pw")) }
		$file = if ($rest.Count) { $rest[0] } else { "forja-$(Get-Date -Format yyyy-MM-dd).zip" }
		try { Invoke-WebRequest -UseBasicParsing -Uri "$base/forja/api/bundle.zip" -Headers $headers -OutFile $file }
		catch { Die "O Studio não respondeu em $base" }
		Ok "Exportado: $file (chaves e histórico não vão junto)"
	}
	"add" {
		if (-not $rest.Count -or -not $rest[0].StartsWith("https://")) { Die "Diga o link https: forja add https://github.com/jdeveloperweb/forja/tree/main/gallery/erp-support [--yes]" }
		$apply = ($rest.Count -gt 1 -and $rest[1] -eq "--yes")
		$url = Get-EnvValue FORJA_PUBLIC_URL
		$base = if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }
		$headers = @{}; $pw = Get-EnvValue FORJA_PASSWORD
		if ($pw) { $headers.Authorization = "Basic " + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("forja:$pw")) }
		$body = [Text.Encoding]::UTF8.GetBytes((@{ url = $rest[0] } | ConvertTo-Json -Compress))
		try {
			$r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$base/forja/api/bundle/from-url?apply=$($apply.ToString().ToLower())" `
				-Headers $headers -ContentType "application/json" -Body $body
			$result = $r.Content | ConvertFrom-Json
		}
		catch {
			$resp = $_.Exception.Response
			if (-not $resp) { Die "O Studio não respondeu em $base" }
			$text = (New-Object IO.StreamReader($resp.GetResponseStream())).ReadToEnd()
			Die "O Studio recusou o link: $text"
		}
		$label = @{ new = "novo"; changed = "substitui o daqui"; same = "já é igual" }
		foreach ($i in $result.items) {
			$what = if ($i.error) { "✗ $($i.error)" } else { $label[$i.status] }
			Write-Host ("  {0,-40} {1}" -f $i.path, $what)
		}
		if ($result.applied) { Ok "Importado. As chaves não vêm junto: cadastre em Modelos e chaves." }
		elseif ($apply) { Die "Nada foi importado: corrija os arquivos marcados com ✗." }
		else { Say "Isso é só a prévia. Para importar: forja add $($rest[0]) --yes" }
	}
	"import" {
		if (-not $rest.Count -or -not (Test-Path $rest[0])) { Die "Diga o zip: forja import forja.zip [--yes]" }
		$apply = ($rest.Count -gt 1 -and $rest[1] -eq "--yes")
		$url = Get-EnvValue FORJA_PUBLIC_URL
		$base = if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }
		$headers = @{}; $pw = Get-EnvValue FORJA_PASSWORD
		if ($pw) { $headers.Authorization = "Basic " + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("forja:$pw")) }
		$bytes = [IO.File]::ReadAllBytes((Resolve-Path $rest[0]))
		try {
			$r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$base/forja/api/bundle?apply=$($apply.ToString().ToLower())" `
				-Headers $headers -ContentType "application/zip" -Body $bytes
			$result = $r.Content | ConvertFrom-Json
		}
		catch {
			$resp = $_.Exception.Response
			if (-not $resp) { Die "O Studio não respondeu em $base" }
			$text = (New-Object IO.StreamReader($resp.GetResponseStream())).ReadToEnd()
			Die "O Studio recusou o zip: $text"
		}
		$label = @{ new = "novo"; changed = "substitui o daqui"; same = "já é igual" }
		foreach ($i in $result.items) {
			$what = if ($i.error) { "✗ $($i.error)" } else { $label[$i.status] }
			Write-Host ("  {0,-40} {1}" -f $i.path, $what)
		}
		if ($result.applied) { Ok "Importado. As chaves não vêm no zip: cadastre em Modelos e chaves." }
		elseif ($apply) { Die "Nada foi importado: corrija os arquivos marcados com ✗." }
		else { Say "Isso é só a prévia. Para importar: forja import $($rest[0]) --yes" }
	}
	{ $_ -in "crivo", "test" } {
		if (-not $rest.Count) { Die "Diga o agente: forja crivo coder [modelo...]" }
		$agent = $rest[0]
		$models = if ($rest.Count -gt 1) { @($rest[1..($rest.Count - 1)]) } else { @() }
		$url = Get-EnvValue FORJA_PUBLIC_URL
		$base = if ($url) { $url.TrimEnd("/") } else { "http://localhost:$(Get-EnvValue FORJA_PORT)" }
		$headers = @{}
		$pw = Get-EnvValue FORJA_PASSWORD
		if ($pw) { $headers.Authorization = "Basic " + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("forja:$pw")) }
		Say "Passando $agent pelo Crivo... (cada caso é uma execução de verdade: pode levar minutos)"
		$body = @{ models = $models } | ConvertTo-Json -Compress
		try {
			$r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri "$base/forja/api/crivo/$agent/check" -Headers $headers `
				-ContentType "application/json; charset=utf-8" -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 7200
			$code = [int]$r.StatusCode; $text = $r.Content
		}
		catch {
			$resp = $_.Exception.Response
			if (-not $resp) { Die "O Studio não respondeu em $base (ele está no ar? forja status)" }
			$code = [int]$resp.StatusCode
			$text = (New-Object IO.StreamReader($resp.GetResponseStream())).ReadToEnd()
		}
		$result = $text | ConvertFrom-Json
		foreach ($m in $result.models) {
			$mark = if ($m.ok) { "✓" } else { "✗" }
			Write-Host "  $mark $($m.model): $($m.score) pontos, $($m.passed)/$($m.cases) casos (mínimo $($result.minScore))"
			foreach ($f in $m.failures) { Write-Host "      ✗ $($f.case): $(($f.notes) -join '; ')" }
		}
		if ($code -eq 200) { Ok "$agent passou no Crivo." } elseif ($code -eq 422) { Die "$agent não passou no Crivo." } else { Die "O Crivo respondeu HTTP $code." }
	}
	default { Get-Content $PSCommandPath -TotalCount 15 | Select-Object -Skip 1 | ForEach-Object { $_ -replace '^# ?', '' } }
}
