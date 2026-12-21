CREATE TABLE IF NOT EXISTS face_records (
    person_id UUID PRIMARY KEY,
    embedding JSONB NOT NULL,
    person JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_face_records_created_at ON face_records (created_at);
