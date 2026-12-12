-- Step 5: InsightFace People & Face Grouping + Multi-Modal AI Descriptions (Video, Document, Audio)

ALTER TABLE media_files
    ADD COLUMN IF NOT EXISTS face_detection_status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS face_detection_error TEXT,
    ADD COLUMN IF NOT EXISTS face_detected_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_media_files_user_face_status
    ON media_files(user_id, face_detection_status);

ALTER TABLE image_descriptions
    ADD COLUMN IF NOT EXISTS media_category VARCHAR(24) NOT NULL DEFAULT 'IMAGE';

CREATE TABLE IF NOT EXISTS people_clusters (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    display_name VARCHAR(120),
    cover_face_id UUID,
    centroid_json TEXT,
    face_count INTEGER NOT NULL DEFAULT 0,
    is_confirmed BOOLEAN NOT NULL DEFAULT FALSE,
    is_hidden BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_people_clusters_user
    ON people_clusters(user_id, is_hidden, face_count DESC);

CREATE TABLE IF NOT EXISTS detected_faces (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    media_file_id UUID NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    person_cluster_id UUID REFERENCES people_clusters(id) ON DELETE SET NULL,
    bbox_x1 DOUBLE PRECISION NOT NULL,
    bbox_y1 DOUBLE PRECISION NOT NULL,
    bbox_x2 DOUBLE PRECISION NOT NULL,
    bbox_y2 DOUBLE PRECISION NOT NULL,
    norm_x1 DOUBLE PRECISION NOT NULL,
    norm_y1 DOUBLE PRECISION NOT NULL,
    norm_x2 DOUBLE PRECISION NOT NULL,
    norm_y2 DOUBLE PRECISION NOT NULL,
    confidence DOUBLE PRECISION NOT NULL,
    quality_score DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    embedding_json TEXT NOT NULL,
    face_thumbnail_path VARCHAR(1024),
    frame_time_seconds DOUBLE PRECISION,
    model_name VARCHAR(80) NOT NULL DEFAULT 'buffalo_l',
    detected_sha256 VARCHAR(64) NOT NULL,
    is_user_verified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_detected_faces_media_file
    ON detected_faces(media_file_id);
CREATE INDEX IF NOT EXISTS idx_detected_faces_cluster
    ON detected_faces(person_cluster_id);
CREATE INDEX IF NOT EXISTS idx_detected_faces_user_cluster
    ON detected_faces(user_id, person_cluster_id);
