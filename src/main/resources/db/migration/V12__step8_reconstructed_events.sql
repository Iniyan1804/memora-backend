-- Step 8: Automatic Chronological Event Clustering & Timeline Reconstruction

CREATE TABLE IF NOT EXISTS reconstructed_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    summary TEXT,
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ NOT NULL,
    place_name VARCHAR(255),
    gps_latitude DOUBLE PRECISION,
    gps_longitude DOUBLE PRECISION,
    user_verified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_reconstructed_events_user_started
    ON reconstructed_events(user_id, started_at DESC);

CREATE TABLE IF NOT EXISTS reconstructed_event_media (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id UUID NOT NULL REFERENCES reconstructed_events(id) ON DELETE CASCADE,
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_reconstructed_event_media UNIQUE (event_id, media_file_id)
);

CREATE INDEX IF NOT EXISTS idx_reconstructed_event_media_event
    ON reconstructed_event_media(event_id, sort_order);
