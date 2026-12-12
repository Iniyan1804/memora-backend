-- Step 7: Multilingual BAAI/bge-m3 Embeddings & Grounded RAG Storage
-- Enables native pgvector when available on the host/container and falls back cleanly on standard PostgreSQL 18.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'vector') THEN
        CREATE EXTENSION IF NOT EXISTS vector;
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS media_embeddings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    media_file_id UUID NOT NULL UNIQUE REFERENCES media_files(id) ON DELETE CASCADE,
    model_name VARCHAR(120) NOT NULL,
    dimensions INTEGER NOT NULL DEFAULT 1024,
    content_sha256 VARCHAR(64) NOT NULL,
    source_text TEXT NOT NULL,
    embedding_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_media_embeddings_user
    ON media_embeddings(user_id, updated_at DESC);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_type WHERE typname = 'vector') THEN
        ALTER TABLE media_embeddings
            ADD COLUMN IF NOT EXISTS embedding_vector vector(1024);
    END IF;
END $$;
