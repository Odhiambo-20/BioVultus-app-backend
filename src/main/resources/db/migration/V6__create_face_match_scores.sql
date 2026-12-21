CREATE TABLE IF NOT EXISTS face_match_scores (
    id UUID PRIMARY KEY,
    match_id UUID NOT NULL,
    person_id VARCHAR(255) NOT NULL,
    similarity DOUBLE PRECISION NOT NULL,
    decision VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_face_match_scores_created_at
    ON face_match_scores (created_at DESC);

CREATE INDEX IF NOT EXISTS idx_face_match_scores_match_id
    ON face_match_scores (match_id);

CREATE INDEX IF NOT EXISTS idx_face_match_scores_person_id
    ON face_match_scores (person_id);
