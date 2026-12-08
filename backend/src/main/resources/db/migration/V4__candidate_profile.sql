CREATE TABLE candidate_profile (
    user_id UUID NOT NULL REFERENCES candidate (id) ON DELETE CASCADE,
    hong_kong_permanent_resident BOOLEAN,
    work_permission TEXT,
    sponsorship_to_start BOOLEAN,
    visa_status TEXT,
    permission_valid_until DATE,
    restriction_notes TEXT,
    full_time_experience_months INTEGER,
    salary_floor_hkd_monthly INTEGER,
    desired_level TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id),
    CONSTRAINT candidate_profile_work_permission_chk CHECK (
        work_permission IS NULL OR work_permission IN ('yes', 'yes_with_restrictions', 'no')
    ),
    CONSTRAINT candidate_profile_desired_level_chk CHECK (
        desired_level IS NULL OR desired_level IN ('entry', 'junior', 'mid', 'senior', 'lead')
    ),
    CONSTRAINT candidate_profile_experience_chk CHECK (
        full_time_experience_months IS NULL OR full_time_experience_months >= 0
    ),
    CONSTRAINT candidate_profile_salary_floor_chk CHECK (
        salary_floor_hkd_monthly IS NULL OR salary_floor_hkd_monthly > 0
    )
);

CREATE TABLE candidate_education_entry (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    degree_level TEXT NOT NULL,
    status TEXT NOT NULL,
    grad_year INT NOT NULL,
    grad_month INT NOT NULL,
    grad_day INT,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE,
    CONSTRAINT candidate_education_level_chk CHECK (
        degree_level IN ('associate', 'bachelor', 'master', 'doctorate')
    ),
    CONSTRAINT candidate_education_status_chk CHECK (status IN ('completed', 'expected')),
    CONSTRAINT candidate_education_month_chk CHECK (grad_month BETWEEN 1 AND 12),
    CONSTRAINT candidate_education_day_chk CHECK (grad_day IS NULL OR grad_day BETWEEN 1 AND 31)
);

CREATE TABLE candidate_language (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    language TEXT NOT NULL,
    level TEXT NOT NULL,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE,
    CONSTRAINT candidate_language_level_chk CHECK (
        level IN ('none', 'basic', 'conversational', 'proficient', 'fluent')
    )
);

CREATE TABLE candidate_preferred_district (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    district TEXT NOT NULL,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE
);

CREATE TABLE candidate_work_mode (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    work_mode TEXT NOT NULL,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE,
    CONSTRAINT candidate_work_mode_chk CHECK (work_mode IN ('onsite', 'hybrid', 'remote'))
);

CREATE TABLE candidate_preferred_employment_type (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    employment_type TEXT NOT NULL,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE,
    CONSTRAINT candidate_employment_type_chk CHECK (
        employment_type IN ('full_time', 'part_time', 'contract', 'temporary', 'internship')
    )
);

CREATE TABLE candidate_target_role (
    user_id UUID NOT NULL,
    position INT NOT NULL,
    role TEXT NOT NULL,
    PRIMARY KEY (user_id, position),
    FOREIGN KEY (user_id) REFERENCES candidate_profile (user_id) ON DELETE CASCADE
);
