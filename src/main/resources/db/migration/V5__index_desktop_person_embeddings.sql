ALTER TABLE persons
    ADD COLUMN IF NOT EXISTS embedding_vector vector(512);

UPDATE persons
SET embedding_vector = (embedding_json->'embedding')::text::vector
WHERE embedding_vector IS NULL;

CREATE INDEX IF NOT EXISTS idx_persons_embedding_hnsw
    ON persons USING hnsw (embedding_vector vector_cosine_ops)
    WITH (m = 16, ef_construction = 128);

ALTER TABLE persons
    ADD CONSTRAINT persons_embedding_vector_not_null
    CHECK (embedding_vector IS NOT NULL) NOT VALID;
