CREATE TABLE security_mail_outbox (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    payload varbinary(max) NOT NULL,
    attempts int NOT NULL DEFAULT 0,
    next_attempt_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    expires_at datetime2(7) NOT NULL
);
CREATE INDEX ix_outbox_next_attempt ON security_mail_outbox(next_attempt_at);
