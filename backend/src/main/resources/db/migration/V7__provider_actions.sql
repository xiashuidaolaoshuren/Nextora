CREATE TABLE llm_action (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES candidate (id),
    purpose TEXT NOT NULL,
    action_id UUID NOT NULL,
    target_id UUID NOT NULL,
    epoch BIGINT NOT NULL,
    intent_fingerprint TEXT NOT NULL,
    disposition TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, purpose, action_id),
    UNIQUE (user_id, id)
);

CREATE TABLE llm_call_log (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES candidate (id),
    llm_action_id UUID NOT NULL,
    attempt_ordinal INTEGER NOT NULL,
    purpose TEXT NOT NULL,
    provider TEXT NOT NULL,
    model TEXT NOT NULL,
    prompt_template_version TEXT NOT NULL,
    input_tokens INTEGER,
    output_tokens INTEGER,
    latency_ms INTEGER NOT NULL,
    outcome TEXT NOT NULL,
    error_kind TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (user_id, llm_action_id) REFERENCES llm_action (user_id, id) ON DELETE CASCADE,
    UNIQUE (llm_action_id, attempt_ordinal)
);
