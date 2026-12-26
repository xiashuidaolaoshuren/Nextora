-- Jobs created before V12 may carry Candidate-supplied child rows without the
-- family-level origin key. Protect only families that have explicit manual or
-- user-edited children; never overwrite an existing origin or infer cleared lists.
UPDATE job j
SET field_origins = j.field_origins
    || CASE WHEN NOT (j.field_origins ? 'languageRequirements') AND EXISTS (
                SELECT 1 FROM job_language_requirement r
                WHERE r.user_id = j.user_id AND r.job_id = j.id
                  AND r.origin IN ('manual', 'user_edited'))
            THEN '{"languageRequirements":"manual"}'::jsonb ELSE '{}'::jsonb END
    || CASE WHEN NOT (j.field_origins ? 'workRightsRestrictions') AND EXISTS (
                SELECT 1 FROM job_work_rights_restriction r
                WHERE r.user_id = j.user_id AND r.job_id = j.id
                  AND r.origin IN ('manual', 'user_edited'))
            THEN '{"workRightsRestrictions":"manual"}'::jsonb ELSE '{}'::jsonb END
    || CASE WHEN NOT (j.field_origins ? 'graduationConditions') AND EXISTS (
                SELECT 1 FROM job_graduation_condition r
                WHERE r.user_id = j.user_id AND r.job_id = j.id
                  AND r.origin IN ('manual', 'user_edited'))
            THEN '{"graduationConditions":"manual"}'::jsonb ELSE '{}'::jsonb END
    || CASE WHEN NOT (j.field_origins ? 'experienceCaps') AND EXISTS (
                SELECT 1 FROM job_experience_cap r
                WHERE r.user_id = j.user_id AND r.job_id = j.id
                  AND r.origin IN ('manual', 'user_edited'))
            THEN '{"experienceCaps":"manual"}'::jsonb ELSE '{}'::jsonb END
    || CASE WHEN NOT (j.field_origins ? 'requirements') AND EXISTS (
                SELECT 1 FROM job_requirement r
                WHERE r.user_id = j.user_id AND r.job_id = j.id
                  AND r.origin IN ('manual', 'user_edited'))
            THEN '{"requirements":"manual"}'::jsonb ELSE '{}'::jsonb END;
