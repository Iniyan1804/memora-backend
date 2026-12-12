-- Step 2: Dedicated Image Metadata & Thumbnail Tracking

CREATE TABLE IF NOT EXISTS image_metadata (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_file_id UUID NOT NULL UNIQUE REFERENCES media_files(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    width INTEGER,
    height INTEGER,
    orientation INTEGER,
    orientation_label VARCHAR(64),
    captured_at TIMESTAMPTZ,
    capture_timezone_offset VARCHAR(16),
    camera_make VARCHAR(120),
    camera_model VARCHAR(120),
    lens_make VARCHAR(120),
    lens_model VARCHAR(120),
    iso_speed INTEGER,
    aperture VARCHAR(32),
    shutter_speed VARCHAR(48),
    focal_length_mm DOUBLE PRECISION,
    flash_fired BOOLEAN,
    flash_description VARCHAR(120),
    white_balance VARCHAR(64),
    color_space VARCHAR(64),
    gps_latitude DOUBLE PRECISION,
    gps_longitude DOUBLE PRECISION,
    gps_altitude DOUBLE PRECISION,
    exif_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    exif_raw_json JSONB,
    thumbnail_path VARCHAR(512),
    thumbnail_width INTEGER,
    thumbnail_height INTEGER,
    thumbnail_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    processed_sha256 VARCHAR(64) NOT NULL,
    processing_error TEXT,
    extracted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_image_metadata_user_captured ON image_metadata(user_id, captured_at DESC);
CREATE INDEX IF NOT EXISTS idx_image_metadata_user_gps ON image_metadata(user_id, gps_latitude, gps_longitude);
CREATE INDEX IF NOT EXISTS idx_image_metadata_user_exif_status ON image_metadata(user_id, exif_status);
CREATE INDEX IF NOT EXISTS idx_image_metadata_media_file ON image_metadata(media_file_id);
