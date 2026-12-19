CREATE TABLE refresh_tokens (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    token_hash binary(32) NOT NULL UNIQUE,
    family_id uniqueidentifier NOT NULL,
    expires_at datetime2(7) NOT NULL,
    revoked_at datetime2(7) NULL,
    replaced_by_id uniqueidentifier NULL REFERENCES refresh_tokens(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    last_used_at datetime2(7) NULL,
    authenticated_at datetime2(7) NOT NULL,
    remember_me bit NOT NULL
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens(user_id, created_at DESC);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens(family_id, revoked_at);
CREATE INDEX ix_refresh_tokens_expiry ON refresh_tokens(expires_at);
CREATE INDEX ix_refresh_tokens_replacement ON refresh_tokens(replaced_by_id);

CREATE TABLE login_history (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NULL REFERENCES users(id),
    outcome nvarchar(32) NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    client_family nvarchar(80) NULL
);
CREATE INDEX ix_login_history_user_time ON login_history(user_id, created_at DESC);
CREATE INDEX ix_login_history_time ON login_history(created_at);

CREATE TABLE email_verification_tokens (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    token_hash binary(32) NOT NULL UNIQUE,
    expires_at datetime2(7) NOT NULL,
    used_at datetime2(7) NULL
);
CREATE INDEX ix_email_verification_user ON email_verification_tokens(user_id);
CREATE INDEX ix_email_verification_expiry ON email_verification_tokens(expires_at);

CREATE TABLE password_reset_tokens (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    token_hash binary(32) NOT NULL UNIQUE,
    expires_at datetime2(7) NOT NULL,
    used_at datetime2(7) NULL
);
CREATE INDEX ix_password_reset_user ON password_reset_tokens(user_id);
CREATE INDEX ix_password_reset_expiry ON password_reset_tokens(expires_at);
