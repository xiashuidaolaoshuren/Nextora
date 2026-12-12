CREATE TABLE cv_version (
    user_id UUID NOT NULL REFERENCES candidate (id) ON DELETE CASCADE,
    id UUID NOT NULL,
    lifecycle TEXT NOT NULL DEFAULT 'active',
    file_name TEXT,
    content_type TEXT,
    file_key UUID,
    storage_epoch BIGINT,
    extracted_text TEXT,
    extraction_state TEXT,
    label TEXT,
    parent_version_id UUID,
    is_default BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (user_id, id),
    UNIQUE (user_id, storage_epoch, file_key),
    CONSTRAINT cv_default_active CHECK (is_default IS NOT TRUE OR lifecycle = 'active'),
    CONSTRAINT cv_extraction_check CHECK (extraction_state IS NULL OR extraction_state IN ('ready', 'low_text', 'no_text', 'failed')),
    CONSTRAINT cv_lifecycle_check CHECK (
        (lifecycle IN ('active', 'archived', 'deletion_pending') AND file_name IS NOT NULL
            AND content_type IS NOT NULL AND file_key IS NOT NULL AND storage_epoch IS NOT NULL
            AND extraction_state IS NOT NULL AND ((extraction_state = 'failed') = (extracted_text IS NULL))
            AND is_default IS NOT NULL AND created_at IS NOT NULL AND updated_at IS NOT NULL AND deleted_at IS NULL)
        OR
        (lifecycle = 'deleted' AND file_name IS NULL AND content_type IS NULL AND file_key IS NULL
            AND storage_epoch IS NULL AND label IS NULL AND parent_version_id IS NULL
            AND extraction_state IS NULL AND extracted_text IS NULL AND is_default IS NULL
            AND created_at IS NULL AND updated_at IS NULL AND deleted_at IS NOT NULL)
    ),
    CONSTRAINT cv_parent_fk FOREIGN KEY (user_id, parent_version_id) REFERENCES cv_version (user_id, id)
);

CREATE UNIQUE INDEX cv_owner_default_idx ON cv_version (user_id) WHERE is_default;
CREATE INDEX cv_owner_pending_idx ON cv_version (user_id, id) WHERE lifecycle = 'deletion_pending';

ALTER TABLE application ADD CONSTRAINT application_submitted_cv_fk
    FOREIGN KEY (user_id, submitted_cv_version_id) REFERENCES cv_version (user_id, id);
