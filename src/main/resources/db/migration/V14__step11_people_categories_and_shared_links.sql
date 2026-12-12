-- Step 11: People Relationship Categories & Shared One-Copy Memory Links

ALTER TABLE people_clusters
    ADD COLUMN IF NOT EXISTS category VARCHAR(60);

CREATE TABLE IF NOT EXISTS media_person_links (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    person_cluster_id UUID NOT NULL REFERENCES people_clusters(id) ON DELETE CASCADE,
    link_source VARCHAR(24) NOT NULL DEFAULT 'MANUAL',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_media_person_link UNIQUE (media_file_id, person_cluster_id)
);

CREATE INDEX IF NOT EXISTS idx_media_person_links_media
    ON media_person_links(media_file_id);
CREATE INDEX IF NOT EXISTS idx_media_person_links_person
    ON media_person_links(person_cluster_id);
