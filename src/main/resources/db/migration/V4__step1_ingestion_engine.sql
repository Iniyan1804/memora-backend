-- Step 1: Memory Source Manager & File Ingestion Engine schema

ALTER TABLE memory_sources
    ADD COLUMN IF NOT EXISTS enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS duplicate_count BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS skipped_count BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS error_count BIGINT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS media_files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    primary_source_id UUID REFERENCES memory_sources(id) ON DELETE SET NULL,
    file_name VARCHAR(255) NOT NULL,
    normalized_path VARCHAR(1024) NOT NULL,
    extension VARCHAR(24) NOT NULL,
    media_category VARCHAR(24) NOT NULL,
    mime_type VARCHAR(128) NOT NULL,
    file_size BIGINT NOT NULL,
    file_created_at TIMESTAMPTZ,
    file_modified_at TIMESTAMPTZ,
    sha256_hash CHAR(64) NOT NULL,
    width INTEGER,
    height INTEGER,
    exif_captured_at TIMESTAMPTZ,
    gps_latitude DOUBLE PRECISION,
    gps_longitude DOUBLE PRECISION,
    camera_make VARCHAR(120),
    camera_model VARCHAR(120),
    duration_seconds DOUBLE PRECISION,
    frame_rate DOUBLE PRECISION,
    sample_rate INTEGER,
    page_count INTEGER,
    processing_status VARCHAR(32) NOT NULL DEFAULT 'INDEXED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_media_files_user_sha256 UNIQUE (user_id, sha256_hash)
);

CREATE INDEX IF NOT EXISTS idx_media_files_user_sha256 ON media_files(user_id, sha256_hash);
CREATE INDEX IF NOT EXISTS idx_media_files_user_category ON media_files(user_id, media_category);
CREATE INDEX IF NOT EXISTS idx_media_files_primary_source ON media_files(primary_source_id);

CREATE TABLE IF NOT EXISTS source_media_links (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_id UUID NOT NULL REFERENCES memory_sources(id) ON DELETE CASCADE,
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    source_file_path VARCHAR(1024) NOT NULL,
    file_size BIGINT NOT NULL,
    file_modified_at TIMESTAMPTZ,
    is_duplicate BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_source_media_path UNIQUE (source_id, source_file_path)
);

CREATE INDEX IF NOT EXISTS idx_source_media_links_source ON source_media_links(source_id);
CREATE INDEX IF NOT EXISTS idx_source_media_links_media ON source_media_links(media_file_id);

CREATE TABLE IF NOT EXISTS scan_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_id UUID NOT NULL REFERENCES memory_sources(id) ON DELETE CASCADE,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    total_discovered BIGINT NOT NULL DEFAULT 0,
    processed_files BIGINT NOT NULL DEFAULT 0,
    newly_indexed BIGINT NOT NULL DEFAULT 0,
    updated_files BIGINT NOT NULL DEFAULT 0,
    duplicate_files BIGINT NOT NULL DEFAULT 0,
    skipped_files BIGINT NOT NULL DEFAULT 0,
    error_count BIGINT NOT NULL DEFAULT 0,
    current_file VARCHAR(512),
    error_message TEXT,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_scan_jobs_source_created ON scan_jobs(source_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_scan_jobs_user_status ON scan_jobs(user_id, status);
