CREATE TABLE application (
    user_id UUID NOT NULL REFERENCES candidate (id) ON DELETE CASCADE,
    id UUID NOT NULL,
    job_id UUID NOT NULL,
    status TEXT NOT NULL DEFAULT 'saved',
    status_revision BIGINT NOT NULL DEFAULT 0,
    deadline DATE,
    notes TEXT,
    applied_at TIMESTAMPTZ,
    submitted_cv_version_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, id),
    CONSTRAINT application_job_fk FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE RESTRICT,
    CONSTRAINT application_status_chk CHECK (
        status IN ('saved', 'preparing', 'applied', 'interviewing', 'offer', 'rejected', 'withdrawn')
    )
);

CREATE INDEX application_owner_job_idx ON application (user_id, job_id);
CREATE INDEX application_owner_status_deadline_idx ON application (user_id, status, deadline, id);

CREATE TABLE application_status_event (
    user_id UUID NOT NULL,
    application_id UUID NOT NULL,
    id UUID NOT NULL,
    action_id UUID NOT NULL,
    from_status TEXT NOT NULL,
    to_status TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    note TEXT,
    status_revision BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT application_event_owner_fk FOREIGN KEY (user_id, application_id)
        REFERENCES application (user_id, id) ON DELETE CASCADE,
    CONSTRAINT application_event_revision_uq UNIQUE (user_id, application_id, status_revision)
);

CREATE TABLE application_action_receipt (
    user_id UUID NOT NULL,
    application_id UUID NOT NULL,
    action_id UUID NOT NULL,
    intent_hash TEXT NOT NULL,
    event_id UUID,
    PRIMARY KEY (user_id, application_id, action_id),
    CONSTRAINT application_receipt_owner_fk FOREIGN KEY (user_id, application_id)
        REFERENCES application (user_id, id) ON DELETE CASCADE,
    CONSTRAINT application_receipt_event_fk FOREIGN KEY (event_id)
        REFERENCES application_status_event (id)
);
