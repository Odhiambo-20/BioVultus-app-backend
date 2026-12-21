CREATE EXTENSION IF NOT EXISTS vector;

ALTER TABLE face_records
    ADD COLUMN IF NOT EXISTS embedding_vector vector(512);

UPDATE face_records
SET embedding_vector = embedding::text::vector
WHERE embedding_vector IS NULL;

CREATE INDEX IF NOT EXISTS idx_face_records_embedding_hnsw
    ON face_records USING hnsw (embedding_vector vector_cosine_ops)
    WITH (m = 16, ef_construction = 128);

ALTER TABLE face_records
    ADD CONSTRAINT face_records_embedding_vector_not_null
    CHECK (embedding_vector IS NOT NULL) NOT VALID;
