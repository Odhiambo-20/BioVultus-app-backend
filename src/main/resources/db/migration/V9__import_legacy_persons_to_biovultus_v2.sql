CREATE EXTENSION IF NOT EXISTS pgcrypto;

ALTER TABLE biovultus_v2.persons
    ADD COLUMN IF NOT EXISTS legacy_person_id VARCHAR(255),
    ADD COLUMN IF NOT EXISTS age VARCHAR(20),
    ADD COLUMN IF NOT EXISTS source_system VARCHAR(50) NOT NULL DEFAULT 'LEGACY_PUBLIC_PERSONS';

CREATE UNIQUE INDEX IF NOT EXISTS uq_biovultus_v2_persons_legacy_id
    ON biovultus_v2.persons (legacy_person_id)
    WHERE legacy_person_id IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM public.persons
        WHERE id IS NULL OR id !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ) THEN
        RAISE EXCEPTION 'Phase 3 stopped: public.persons contains an ID that is not a UUID';
    END IF;
END $$;

INSERT INTO biovultus_v2.persons (
    id, enrollment_number, first_name, middle_name, last_name, age,
    gender, address, other_one, other_two, status, created_at, updated_at,
    legacy_person_id, source_system
)
SELECT
    p.id::uuid,
    p.enrollment_index,
    NULLIF(p.metadata_json->>'firstName', ''),
    NULLIF(p.metadata_json->>'middleName', ''),
    NULLIF(p.metadata_json->>'lastName', ''),
    NULLIF(p.metadata_json->>'age', ''),
    NULLIF(p.metadata_json->>'gender', ''),
    NULLIF(p.metadata_json->>'address', ''),
    NULLIF(p.metadata_json->>'otherOne', ''),
    NULLIF(p.metadata_json->>'otherTwo', ''),
    NULLIF(p.metadata_json->>'status', ''),
    COALESCE(p.created_at, CURRENT_TIMESTAMP),
    COALESCE(p.created_at, CURRENT_TIMESTAMP),
    p.id,
    'LEGACY_PUBLIC_PERSONS'
FROM public.persons p
ON CONFLICT (id) DO UPDATE SET
    enrollment_number = EXCLUDED.enrollment_number,
    first_name = EXCLUDED.first_name,
    middle_name = EXCLUDED.middle_name,
    last_name = EXCLUDED.last_name,
    age = EXCLUDED.age,
    gender = EXCLUDED.gender,
    address = EXCLUDED.address,
    other_one = EXCLUDED.other_one,
    other_two = EXCLUDED.other_two,
    status = EXCLUDED.status,
    updated_at = EXCLUDED.updated_at;

INSERT INTO biovultus_v2.person_images (
    id, person_id, storage_key, sha256, is_primary, capture_source, created_at
)
SELECT
    gen_random_uuid(),
    p.id::uuid,
    p.photo_path,
    p.photo_sha256,
    TRUE,
    'LEGACY_IMPORT',
    COALESCE(p.created_at, CURRENT_TIMESTAMP)
FROM public.persons p
WHERE NULLIF(p.photo_path, '') IS NOT NULL
  AND NOT EXISTS (
      SELECT 1
      FROM biovultus_v2.person_images i
      WHERE i.person_id = p.id::uuid
        AND i.storage_key = p.photo_path
        AND i.deleted_at IS NULL
  );

INSERT INTO biovultus_v2.biometric_templates (
    id, person_id, algorithm_name, model_version, embedding_dimension,
    embedding_vector, source_image_id, is_active, created_at
)
SELECT
    gen_random_uuid(),
    p.id::uuid,
    'AdaFace',
    'legacy-import',
    vector_dims(p.embedding_vector),
    p.embedding_vector,
    (
        SELECT i.id
        FROM biovultus_v2.person_images i
        WHERE i.person_id = p.id::uuid
          AND i.deleted_at IS NULL
        ORDER BY i.is_primary DESC, i.created_at ASC
        LIMIT 1
    ),
    TRUE,
    COALESCE(p.created_at, CURRENT_TIMESTAMP)
FROM public.persons p
WHERE p.embedding_vector IS NOT NULL
  AND vector_dims(p.embedding_vector) = 512
  AND NOT EXISTS (
      SELECT 1
      FROM biovultus_v2.biometric_templates t
      WHERE t.person_id = p.id::uuid
        AND t.is_active
  );

INSERT INTO biovultus_v2.person_status_history (
    id, person_id, status, effective_from, created_at
)
SELECT
    gen_random_uuid(),
    v.id,
    COALESCE(NULLIF(v.status, ''), 'UNSPECIFIED'),
    v.created_at,
    v.created_at
FROM biovultus_v2.persons v
WHERE NOT EXISTS (
    SELECT 1
    FROM biovultus_v2.person_status_history h
    WHERE h.person_id = v.id
);
