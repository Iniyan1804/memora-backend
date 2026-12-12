-- Step 6: Editable Personal Memory Notes (strictly separate from AI-generated descriptions)

CREATE TABLE IF NOT EXISTS personal_memory_notes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title VARCHAR(200),
    note_text TEXT NOT NULL,
    place_context VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_personal_memory_notes_user
    ON personal_memory_notes(user_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS media_file_note_links (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    note_id UUID NOT NULL REFERENCES personal_memory_notes(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_media_file_note UNIQUE (media_file_id, note_id)
);

CREATE INDEX IF NOT EXISTS idx_media_file_note_links_media
    ON media_file_note_links(media_file_id);
CREATE INDEX IF NOT EXISTS idx_media_file_note_links_note
    ON media_file_note_links(note_id);
