-- Step 3: AI Image Object Detection schema

ALTER TABLE media_files
    ADD COLUMN IF NOT EXISTS object_detection_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS object_detection_model VARCHAR(80),
    ADD COLUMN IF NOT EXISTS object_detected_sha256 VARCHAR(64),
    ADD COLUMN IF NOT EXISTS object_detection_error TEXT,
    ADD COLUMN IF NOT EXISTS object_detected_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_media_files_user_obj_status ON media_files(user_id, object_detection_status);

CREATE TABLE IF NOT EXISTS image_detected_objects (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    label VARCHAR(100) NOT NULL,
    category VARCHAR(64) NOT NULL DEFAULT 'objects',
    confidence DOUBLE PRECISION NOT NULL,
    bbox_x1 DOUBLE PRECISION NOT NULL,
    bbox_y1 DOUBLE PRECISION NOT NULL,
    bbox_x2 DOUBLE PRECISION NOT NULL,
    bbox_y2 DOUBLE PRECISION NOT NULL,
    norm_x1 DOUBLE PRECISION NOT NULL,
    norm_y1 DOUBLE PRECISION NOT NULL,
    norm_x2 DOUBLE PRECISION NOT NULL,
    norm_y2 DOUBLE PRECISION NOT NULL,
    image_width INTEGER,
    image_height INTEGER,
    model_name VARCHAR(80) NOT NULL,
    detected_sha256 VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_detected_objects_media_file ON image_detected_objects(media_file_id);
CREATE INDEX IF NOT EXISTS idx_detected_objects_user_label ON image_detected_objects(user_id, LOWER(label));
CREATE INDEX IF NOT EXISTS idx_detected_objects_user_category ON image_detected_objects(user_id, category);
