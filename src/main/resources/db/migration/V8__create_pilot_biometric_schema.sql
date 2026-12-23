CREATE SCHEMA IF NOT EXISTS biovultus_v2;

CREATE TABLE IF NOT EXISTS biovultus_v2.persons (
    id UUID PRIMARY KEY,
    enrollment_number BIGINT UNIQUE,
    first_name VARCHAR(150),
    middle_name VARCHAR(150),
    last_name VARCHAR(150),
    date_of_birth DATE,
    gender VARCHAR(50),
    address TEXT,
    other_one TEXT,
    other_two TEXT,
    status VARCHAR(50),
    status_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by UUID,
    updated_by UUID,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS biovultus_v2.person_images (
    id UUID PRIMARY KEY,
    person_id UUID NOT NULL REFERENCES biovultus_v2.persons(id),
    storage_key TEXT NOT NULL,
    original_filename TEXT,
    mime_type VARCHAR(100),
    file_size_bytes BIGINT,
    sha256 CHAR(64),
    width INTEGER,
    height INTEGER,
    capture_source VARCHAR(50),
    is_primary BOOLEAN NOT NULL DEFAULT FALSE,
    encryption_key_id VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by UUID,
    deleted_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS biovultus_v2.biometric_templates (
    id UUID PRIMARY KEY,
    person_id UUID NOT NULL REFERENCES biovultus_v2.persons(id),
    biometric_type VARCHAR(30) NOT NULL DEFAULT 'FACE',
    algorithm_name VARCHAR(100) NOT NULL,
    model_version VARCHAR(100) NOT NULL,
    embedding_dimension INTEGER NOT NULL,
    embedding_vector vector(512) NOT NULL,
    quality_score DOUBLE PRECISION,
    source_image_id UUID REFERENCES biovultus_v2.person_images(id),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by UUID,
    revoked_at TIMESTAMPTZ,
    revoked_by UUID,
    revocation_reason TEXT
);

CREATE INDEX IF NOT EXISTS idx_biovultus_v2_biometric_templates_vector
    ON biovultus_v2.biometric_templates USING hnsw (embedding_vector vector_cosine_ops);

CREATE TABLE IF NOT EXISTS biovultus_v2.person_status_history (
    id UUID PRIMARY KEY,
    person_id UUID NOT NULL REFERENCES biovultus_v2.persons(id),
    status VARCHAR(50) NOT NULL,
    reason TEXT,
    effective_from TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    effective_until TIMESTAMPTZ,
    changed_by UUID,
    approved_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS biovultus_v2.enrollments (
    id UUID PRIMARY KEY,
    person_id UUID NOT NULL REFERENCES biovultus_v2.persons(id),
    enrollment_number BIGINT,
    enrollment_source VARCHAR(50),
    device_id UUID,
    operator_id UUID,
    location_id UUID,
    quality_score DOUBLE PRECISION,
    workflow_status VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    submitted_at TIMESTAMPTZ,
    approved_at TIMESTAMPTZ,
    approved_by UUID,
    rejected_at TIMESTAMPTZ,
    rejection_reason TEXT
);

CREATE TABLE IF NOT EXISTS biovultus_v2.enrollment_reviews (
    id UUID PRIMARY KEY,
    enrollment_id UUID NOT NULL REFERENCES biovultus_v2.enrollments(id),
    reviewer_id UUID,
    decision VARCHAR(50) NOT NULL,
    comments TEXT,
    reviewed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS biovultus_v2.scan_sessions (
    id UUID PRIMARY KEY,
    operator_id UUID,
    device_id UUID,
    location_id UUID,
    source VARCHAR(30) NOT NULL,
    camera_direction VARCHAR(30),
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    status VARCHAR(50) NOT NULL,
    failure_reason TEXT,
    app_version VARCHAR(100)
);

CREATE TABLE IF NOT EXISTS biovultus_v2.scan_faces (
    id UUID PRIMARY KEY,
    scan_session_id UUID NOT NULL REFERENCES biovultus_v2.scan_sessions(id),
    face_index INTEGER NOT NULL,
    confidence DOUBLE PRECISION,
    quality_score DOUBLE PRECISION,
    bbox_left DOUBLE PRECISION,
    bbox_top DOUBLE PRECISION,
    bbox_width DOUBLE PRECISION,
    bbox_height DOUBLE PRECISION,
    landmarks_count INTEGER,
    distance_class VARCHAR(30),
    frame_index INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS biovultus_v2.match_requests (
    id UUID PRIMARY KEY,
    scan_session_id UUID REFERENCES biovultus_v2.scan_sessions(id),
    scan_face_id UUID REFERENCES biovultus_v2.scan_faces(id),
    algorithm_name VARCHAR(100),
    model_version VARCHAR(100),
    embedding_dimension INTEGER,
    threshold_used DOUBLE PRECISION,
    candidate_limit INTEGER,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    decision VARCHAR(50),
    error_code VARCHAR(100),
    error_message TEXT
);

CREATE TABLE IF NOT EXISTS biovultus_v2.match_candidates (
    id UUID PRIMARY KEY,
    match_request_id UUID NOT NULL REFERENCES biovultus_v2.match_requests(id),
    person_id UUID REFERENCES biovultus_v2.persons(id),
    template_id UUID REFERENCES biovultus_v2.biometric_templates(id),
    similarity DOUBLE PRECISION NOT NULL,
    rank INTEGER,
    threshold_used DOUBLE PRECISION,
    accepted BOOLEAN NOT NULL DEFAULT FALSE,
    decision_reason VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS biovultus_v2.audit_events (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    actor_user_id UUID,
    actor_device_id UUID,
    action VARCHAR(150) NOT NULL,
    resource_type VARCHAR(100) NOT NULL,
    resource_id UUID,
    request_id UUID,
    ip_address INET,
    user_agent TEXT,
    location_id UUID,
    result VARCHAR(50),
    failure_reason TEXT,
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
