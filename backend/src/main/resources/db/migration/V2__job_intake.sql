CREATE TABLE job (
    user_id UUID NOT NULL REFERENCES candidate (id) ON DELETE CASCADE,
    id UUID NOT NULL,
    raw_text TEXT,
    source_url TEXT,
    sanitized_text TEXT,
    duplicate_key TEXT,
    status TEXT NOT NULL,
    title TEXT,
    hiring_company TEXT,
    poster_name TEXT,
    poster_type TEXT,
    district TEXT,
    work_mode TEXT,
    salary_min_hkd_monthly INTEGER,
    salary_max_hkd_monthly INTEGER,
    deadline DATE,
    employment_type TEXT,
    experience_level TEXT,
    field_origins JSONB NOT NULL DEFAULT '{}'::jsonb,
    requirements_revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, id),
    CONSTRAINT job_status_chk CHECK (status IN ('manual', 'extracted', 'needs_review')),
    CONSTRAINT job_poster_type_chk CHECK (
        poster_type IS NULL OR poster_type IN ('employer', 'recruiter', 'unknown')
    ),
    CONSTRAINT job_work_mode_chk CHECK (work_mode IS NULL OR work_mode IN ('onsite', 'hybrid', 'remote')),
    CONSTRAINT job_employment_type_chk CHECK (
        employment_type IS NULL
        OR employment_type IN ('full_time', 'part_time', 'contract', 'temporary', 'internship')
    ),
    CONSTRAINT job_experience_level_chk CHECK (
        experience_level IS NULL
        OR experience_level IN ('entry', 'junior', 'mid', 'senior', 'lead')
    )
);

CREATE INDEX job_owner_duplicate_key_idx ON job (user_id, duplicate_key) WHERE duplicate_key IS NOT NULL;
CREATE INDEX job_owner_created_idx ON job (user_id, created_at DESC, id DESC);

CREATE TABLE job_sanitization_notice (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    position INT NOT NULL,
    start_offset INT NOT NULL,
    end_offset INT NOT NULL,
    reason TEXT NOT NULL,
    PRIMARY KEY (user_id, job_id, position),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_sanitization_reason_chk CHECK (
        reason IN ('control_character', 'zero_width_character', 'apparent_model_instruction')
    )
);

CREATE TABLE job_language_requirement (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    id UUID NOT NULL,
    position INT NOT NULL,
    language TEXT NOT NULL,
    level TEXT,
    quoted_sentence TEXT,
    origin TEXT NOT NULL DEFAULT 'manual',
    PRIMARY KEY (id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_language_level_chk CHECK (
        level IS NULL OR level IN ('basic', 'conversational', 'proficient', 'fluent')
    )
);

CREATE TABLE job_work_rights_restriction (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    id UUID NOT NULL,
    position INT NOT NULL,
    kind TEXT NOT NULL,
    timing TEXT,
    quoted_sentence TEXT,
    origin TEXT NOT NULL DEFAULT 'manual',
    PRIMARY KEY (id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_work_rights_kind_chk CHECK (
        kind IN (
            'permanent_residency',
            'work_permission',
            'sponsorship_to_start',
            'no_sponsorship_now_or_future'
        )
    )
);

CREATE TABLE job_graduation_condition (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    id UUID NOT NULL,
    position INT NOT NULL,
    accepts_expected BOOLEAN NOT NULL,
    window_kind TEXT NOT NULL,
    relative_months INTEGER,
    cohort_year INTEGER,
    date_from DATE,
    date_to DATE,
    degree_level TEXT,
    reference_date DATE,
    quoted_sentence TEXT,
    origin TEXT NOT NULL DEFAULT 'manual',
    PRIMARY KEY (id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_grad_window_kind_chk CHECK (window_kind IN ('relative', 'cohort', 'date_range')),
    CONSTRAINT job_grad_degree_chk CHECK (
        degree_level IS NULL OR degree_level IN ('associate', 'bachelor', 'master', 'doctorate')
    )
);

CREATE TABLE job_experience_cap (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    id UUID NOT NULL,
    position INT NOT NULL,
    max_months INTEGER NOT NULL,
    scope TEXT,
    quoted_sentence TEXT,
    origin TEXT NOT NULL DEFAULT 'manual',
    PRIMARY KEY (id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_experience_cap_months_chk CHECK (max_months >= 0)
);

CREATE TABLE job_requirement (
    user_id UUID NOT NULL,
    job_id UUID NOT NULL,
    id UUID NOT NULL,
    position INT NOT NULL,
    text TEXT NOT NULL,
    priority TEXT NOT NULL,
    origin TEXT NOT NULL DEFAULT 'manual',
    PRIMARY KEY (id),
    FOREIGN KEY (user_id, job_id) REFERENCES job (user_id, id) ON DELETE CASCADE,
    CONSTRAINT job_requirement_priority_chk CHECK (priority IN ('must_have', 'nice_to_have'))
);

