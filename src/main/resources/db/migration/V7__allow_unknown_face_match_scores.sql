ALTER TABLE face_match_scores
    ALTER COLUMN person_id DROP NOT NULL;

CREATE INDEX IF NOT EXISTS idx_face_match_scores_decision_created_at
    ON face_match_scores (decision, created_at DESC);
