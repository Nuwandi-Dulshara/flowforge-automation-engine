CREATE TABLE mfa_login_challenges (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    token_hash binary(32) NOT NULL UNIQUE,
    expires_at datetime2(7) NOT NULL,
    remember_me bit NOT NULL,
    attempts int NOT NULL DEFAULT 0,
    used_at datetime2(7) NULL
);
CREATE INDEX ix_mfa_challenge_user ON mfa_login_challenges(user_id);
CREATE INDEX ix_mfa_challenge_expiry ON mfa_login_challenges(expires_at);
