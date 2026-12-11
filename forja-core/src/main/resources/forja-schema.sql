CREATE TABLE IF NOT EXISTS forja_runs (
	id TEXT PRIMARY KEY,
	agent TEXT NOT NULL,
	session TEXT,
	model TEXT,
	input TEXT,
	output TEXT,
	status TEXT NOT NULL,
	started_at INTEGER NOT NULL,
	duration_ms INTEGER,
	ttft_ms INTEGER,
	prompt_tokens INTEGER,
	completion_tokens INTEGER,
	model_calls INTEGER,
	model_ms INTEGER,
	tool_calls INTEGER,
	tool_errors INTEGER,
	repairs INTEGER,
	error TEXT,
	source TEXT,
	trace TEXT
);
CREATE INDEX IF NOT EXISTS forja_runs_agent ON forja_runs(agent, started_at);

CREATE TABLE IF NOT EXISTS forja_memories (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	agent TEXT NOT NULL,
	text TEXT NOT NULL,
	source TEXT,
	created_at INTEGER NOT NULL,
	embedding TEXT
);
CREATE INDEX IF NOT EXISTS forja_memories_agent ON forja_memories(agent);

CREATE TABLE IF NOT EXISTS forja_knowledge (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	base TEXT NOT NULL,
	document TEXT NOT NULL,
	chunk INTEGER NOT NULL,
	text TEXT NOT NULL,
	embedding TEXT,
	created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS forja_knowledge_base ON forja_knowledge(base);

CREATE TABLE IF NOT EXISTS forja_crivo (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	batch TEXT NOT NULL,
	agent TEXT NOT NULL,
	model TEXT NOT NULL,
	case_id TEXT NOT NULL,
	score REAL NOT NULL,
	passed INTEGER NOT NULL,
	duration_ms INTEGER,
	ttft_ms INTEGER,
	completion_tokens INTEGER,
	tool_calls INTEGER,
	repairs INTEGER,
	detail TEXT,
	run_id TEXT,
	run_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS forja_crivo_agent ON forja_crivo(agent, run_at);

CREATE TABLE IF NOT EXISTS forja_secrets (
	name TEXT PRIMARY KEY,
	value TEXT NOT NULL,
	updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS forja_providers (
	name TEXT PRIMARY KEY,
	kind TEXT NOT NULL,
	base_url TEXT,
	key_ref TEXT,
	models TEXT,
	price_in REAL,
	price_out REAL,
	updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS forja_kv (
	ns TEXT NOT NULL,
	key TEXT NOT NULL,
	value TEXT NOT NULL,
	updated_at INTEGER NOT NULL,
	PRIMARY KEY (ns, key)
);

CREATE TABLE IF NOT EXISTS forja_spend (
	run_id TEXT PRIMARY KEY,
	agent TEXT NOT NULL,
	usd REAL NOT NULL,
	at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS forja_spend_agent ON forja_spend(agent, at);

CREATE TABLE IF NOT EXISTS forja_agent_versions (
	agent TEXT NOT NULL,
	version INTEGER NOT NULL,
	yaml TEXT NOT NULL,
	saved_at INTEGER NOT NULL,
	note TEXT,
	published INTEGER NOT NULL DEFAULT 0,
	PRIMARY KEY (agent, version)
);

CREATE TABLE IF NOT EXISTS forja_replays (
	run_id TEXT PRIMARY KEY,
	replay_of TEXT NOT NULL,
	step INTEGER NOT NULL,
	changes TEXT,
	created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS forja_replays_of ON forja_replays(replay_of, created_at);
