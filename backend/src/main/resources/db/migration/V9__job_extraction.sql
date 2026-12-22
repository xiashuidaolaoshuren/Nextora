ALTER TABLE job ADD COLUMN extraction_reviews JSONB NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE job ADD COLUMN legacy_ambiguous_fields JSONB NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE job ADD COLUMN extraction_action_id UUID;

-- Backfill Candidate ownership for pre-V9 values. Historical clears cannot be recovered;
-- an edited legacy Job therefore marks remaining empty keys as ambiguous.
WITH owned AS (
    SELECT j.user_id, j.id,
           j.field_origins || jsonb_strip_nulls(jsonb_build_object(
               'title', CASE WHEN j.title IS NOT NULL THEN 'manual' END,
               'hiringCompany', CASE WHEN j.hiring_company IS NOT NULL THEN 'manual' END,
               'posterName', CASE WHEN j.poster_name IS NOT NULL THEN 'manual' END,
               'posterType', CASE WHEN j.poster_type IS NOT NULL THEN 'manual' END,
               'district', CASE WHEN j.district IS NOT NULL THEN 'manual' END,
               'workMode', CASE WHEN j.work_mode IS NOT NULL THEN 'manual' END,
               'salaryMinHkdMonthly', CASE WHEN j.salary_min_hkd_monthly IS NOT NULL THEN 'manual' END,
               'salaryMaxHkdMonthly', CASE WHEN j.salary_max_hkd_monthly IS NOT NULL THEN 'manual' END,
               'deadline', CASE WHEN j.deadline IS NOT NULL THEN 'manual' END,
               'employmentType', CASE WHEN j.employment_type IS NOT NULL THEN 'manual' END,
               'experienceLevel', CASE WHEN j.experience_level IS NOT NULL THEN 'manual' END
           )) || CASE WHEN EXISTS (SELECT 1 FROM job_language_requirement r WHERE r.user_id=j.user_id AND r.job_id=j.id) THEN '{"languageRequirements":"manual"}'::jsonb ELSE '{}'::jsonb END
             || CASE WHEN EXISTS (SELECT 1 FROM job_work_rights_restriction r WHERE r.user_id=j.user_id AND r.job_id=j.id) THEN '{"workRightsRestrictions":"manual"}'::jsonb ELSE '{}'::jsonb END
             || CASE WHEN EXISTS (SELECT 1 FROM job_graduation_condition r WHERE r.user_id=j.user_id AND r.job_id=j.id) THEN '{"graduationConditions":"manual"}'::jsonb ELSE '{}'::jsonb END
             || CASE WHEN EXISTS (SELECT 1 FROM job_experience_cap r WHERE r.user_id=j.user_id AND r.job_id=j.id) THEN '{"experienceCaps":"manual"}'::jsonb ELSE '{}'::jsonb END
             || CASE WHEN EXISTS (SELECT 1 FROM job_requirement r WHERE r.user_id=j.user_id AND r.job_id=j.id) THEN '{"requirements":"manual"}'::jsonb ELSE '{}'::jsonb END AS origins
    FROM job j
), ambiguous AS (
    SELECT o.user_id, o.id, o.origins,
           CASE WHEN j.updated_at <> j.created_at THEN
               to_jsonb(ARRAY(
                   SELECT k FROM unnest(ARRAY[
                       'title','hiringCompany','posterName','posterType','district','workMode',
                       'salaryMinHkdMonthly','salaryMaxHkdMonthly','deadline','employmentType','experienceLevel',
                       'languageRequirements','workRightsRestrictions','graduationConditions','experienceCaps','requirements'
                   ]) AS k WHERE NOT (o.origins ? k)
               ))
           ELSE '[]'::jsonb END AS legacy
    FROM owned o JOIN job j ON j.user_id=o.user_id AND j.id=o.id
)
UPDATE job j SET field_origins = a.origins, legacy_ambiguous_fields = a.legacy
FROM ambiguous a WHERE j.user_id=a.user_id AND j.id=a.id;
