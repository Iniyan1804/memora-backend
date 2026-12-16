-- Step 14: Editable Memory Diaries & Printable PDF Export
CREATE TABLE IF NOT EXISTS memory_diaries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    subtitle VARCHAR(255),
    source_type VARCHAR(32) NOT NULL DEFAULT 'CUSTOM',
    source_ref_id UUID,
    narrative_intro TEXT,
    theme_style VARCHAR(32) NOT NULL DEFAULT 'WARM_JOURNAL',
    cover_media_file_id UUID REFERENCES media_files(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_memory_diaries_user_updated
    ON memory_diaries (user_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS memory_diary_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    diary_id UUID NOT NULL REFERENCES memory_diaries(id) ON DELETE CASCADE,
    media_file_id UUID REFERENCES media_files(id) ON DELETE SET NULL,
    entry_title VARCHAR(200),
    caption_text TEXT,
    story_note TEXT,
    memory_date_label VARCHAR(120),
    location_label VARCHAR(180),
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_memory_diary_entries_diary_order
    ON memory_diary_entries (diary_id, sort_order ASC, created_at ASC);
