CREATE TABLE mfa_credentials (
    user_id uniqueidentifier NOT NULL PRIMARY KEY REFERENCES users(id),
    encrypted_secret varbinary(512) NOT NULL,
    enabled_at datetime2(7) NULL,
    enrollment_expires_at datetime2(7) NOT NULL,
    last_accepted_step bigint NULL
);

CREATE TABLE mfa_recovery_codes (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    code_hash binary(32) NOT NULL,
    used_at datetime2(7) NULL,
    UNIQUE (user_id, code_hash)
);

CREATE TABLE user_settings (
    user_id uniqueidentifier NOT NULL PRIMARY KEY REFERENCES users(id),
    theme nvarchar(10) NOT NULL DEFAULT 'SYSTEM' CHECK (theme IN ('SYSTEM', 'LIGHT', 'DARK')),
    timezone nvarchar(64) NOT NULL DEFAULT 'UTC',
    security_notification_preferences nvarchar(1000) NOT NULL DEFAULT '{}'
);
