-- Align sha256_hash column type with Hibernate VARCHAR(64) mapping
ALTER TABLE media_files
    ALTER COLUMN sha256_hash TYPE VARCHAR(64);
