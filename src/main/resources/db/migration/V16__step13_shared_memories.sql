-- Step 13: Two-User Request/Accept Sharing & Revocable Share Links

CREATE TABLE IF NOT EXISTS memory_shares (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recipient_user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    resource_type VARCHAR(24) NOT NULL,
    resource_id UUID NOT NULL,
    permission VARCHAR(24) NOT NULL DEFAULT 'DOWNLOAD',
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    share_token VARCHAR(64) UNIQUE,
    message TEXT,
    responded_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_memory_shares_recipient_status
    ON memory_shares(recipient_user_id, status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_memory_shares_owner
    ON memory_shares(owner_user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_memory_shares_token
    ON memory_shares(share_token);
