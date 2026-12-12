-- Memory sources (connected drives/folders) and source linkage on memories

CREATE TABLE IF NOT EXISTS memory_sources (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    source_mode VARCHAR(24) NOT NULL DEFAULT 'DESKTOP_PATH',
    folder_name VARCHAR(255) NOT NULL,
    root_path VARCHAR(1024) NOT NULL,
    is_drive BOOLEAN NOT NULL DEFAULT FALSE,
    photo_count BIGINT NOT NULL DEFAULT 0,
    video_count BIGINT NOT NULL DEFAULT 0,
    audio_count BIGINT NOT NULL DEFAULT 0,
    document_count BIGINT NOT NULL DEFAULT 0,
    other_count BIGINT NOT NULL DEFAULT 0,
    total_bytes BIGINT NOT NULL DEFAULT 0,
    scan_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    last_scanned_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_source_path UNIQUE (user_id, root_path)
);

CREATE INDEX IF NOT EXISTS idx_memory_sources_user ON memory_sources(user_id);

ALTER TABLE memories
    ADD COLUMN IF NOT EXISTS source_id UUID REFERENCES memory_sources(id) ON DELETE CASCADE;

CREATE UNIQUE INDEX IF NOT EXISTS uq_memories_user_storage_key ON memories(user_id, storage_key);
