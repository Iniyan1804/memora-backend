-- Step 1B (Phase 4): Florence-2 AI Image Descriptions (kept strictly separate from personal user notes)

ALTER TABLE media_files
    ADD COLUMN IF NOT EXISTS description_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS description_error TEXT,
    ADD COLUMN IF NOT EXISTS described_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_media_files_user_desc_status ON media_files(user_id, description_status);

CREATE TABLE IF NOT EXISTS image_descriptions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_file_id UUID NOT NULL UNIQUE REFERENCES media_files(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    short_caption TEXT,
    description_text TEXT NOT NULL,
    model_name VARCHAR(120) NOT NULL,
    provider VARCHAR(64) NOT NULL DEFAULT 'local-florence-2',
    is_ai_generated BOOLEAN NOT NULL DEFAULT TRUE,
    described_sha256 VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_image_descriptions_media_file ON image_descriptions(media_file_id);
CREATE INDEX IF NOT EXISTS idx_image_descriptions_user ON image_descriptions(user_id);
