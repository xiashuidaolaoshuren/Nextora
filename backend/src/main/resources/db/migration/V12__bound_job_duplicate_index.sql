DROP INDEX job_owner_duplicate_key_idx;

CREATE INDEX job_owner_duplicate_key_idx
    ON job (user_id, left(duplicate_key, 128))
    WHERE duplicate_key IS NOT NULL;
