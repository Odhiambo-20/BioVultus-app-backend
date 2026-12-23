-- Register already-imported V2 persons as approved legacy enrollments.
-- Idempotent: safe to run after future synchronization migrations.
INSERT INTO biovultus_v2.enrollments (
    id,
    person_id,
    enrollment_number,
    enrollment_source,
    quality_score,
    workflow_status,
    submitted_at,
    approved_at
)
SELECT
    gen_random_uuid(),
    p.id,
    p.enrollment_number,
    'LEGACY_IMPORT',
    NULL,
    'APPROVED',
    p.created_at,
    p.created_at
FROM biovultus_v2.persons p
WHERE NOT EXISTS (
    SELECT 1
    FROM biovultus_v2.enrollments e
    WHERE e.person_id = p.id
);
