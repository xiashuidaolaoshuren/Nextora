ALTER TABLE llm_call_log ADD CONSTRAINT llm_call_log_user_id_id_key UNIQUE (user_id, id);

CREATE TABLE evidence_fit_attempt (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    refresh_sequence BIGINT NOT NULL,
    action_id UUID NOT NULL,
    job_requirements_revision BIGINT NOT NULL,
    confirmed_evidence_revision BIGINT NOT NULL,
    admitted_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    input_hash TEXT NOT NULL,
    model_call_id UUID,
    usable BOOLEAN NOT NULL DEFAULT FALSE,
    mappings JSONB,
    PRIMARY KEY (user_id, job_id, refresh_sequence),
    UNIQUE (user_id, action_id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    FOREIGN KEY (user_id, model_call_id) REFERENCES llm_call_log (user_id, id),
    CONSTRAINT evidence_fit_attempt_sequence_chk CHECK (refresh_sequence > 0),
    CONSTRAINT evidence_fit_attempt_payload_chk CHECK (published_at IS NOT NULL OR mappings IS NULL)
);

CREATE INDEX evidence_fit_attempt_job_idx
    ON evidence_fit_attempt (user_id, job_id, refresh_sequence DESC);
