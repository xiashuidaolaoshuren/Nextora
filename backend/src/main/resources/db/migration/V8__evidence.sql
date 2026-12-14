ALTER TABLE workspace_state ADD COLUMN confirmed_evidence_revision BIGINT NOT NULL DEFAULT 0;

CREATE TABLE evidence_item (
    user_id UUID NOT NULL REFERENCES candidate (id) ON DELETE CASCADE,
    id UUID NOT NULL,
    kind TEXT NOT NULL,
    title TEXT NOT NULL,
    description TEXT NOT NULL,
    organization TEXT,
    start_date TEXT,
    end_date TEXT,
    source TEXT NOT NULL,
    cv_version_id UUID,
    status TEXT NOT NULL,
    source_closed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, id),
    CONSTRAINT evidence_kind_chk CHECK (kind IN ('experience', 'project', 'education', 'skill', 'certification')),
    CONSTRAINT evidence_source_chk CHECK (source IN ('manual', 'cv_import')),
    CONSTRAINT evidence_status_chk CHECK (status IN ('suggested', 'confirmed', 'rejected')),
    CONSTRAINT evidence_provenance_chk CHECK (
        (source = 'manual' AND cv_version_id IS NULL AND source_closed IS FALSE)
        OR (source = 'cv_import' AND cv_version_id IS NOT NULL)
    ),
    CONSTRAINT evidence_title_chk CHECK (length(btrim(title)) > 0),
    CONSTRAINT evidence_description_chk CHECK (length(btrim(description)) > 0),
    CONSTRAINT evidence_cv_fk FOREIGN KEY (user_id, cv_version_id) REFERENCES cv_version (user_id, id)
);

CREATE INDEX evidence_owner_list_idx ON evidence_item (user_id, created_at, id);
CREATE INDEX evidence_owner_cv_idx ON evidence_item (user_id, cv_version_id);
CREATE INDEX evidence_owner_confirmed_idx ON evidence_item (user_id) WHERE status = 'confirmed';
