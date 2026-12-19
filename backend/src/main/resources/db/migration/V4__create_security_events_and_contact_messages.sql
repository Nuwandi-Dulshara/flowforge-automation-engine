CREATE TABLE security_events (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    user_id uniqueidentifier NULL REFERENCES users(id),
    event_type nvarchar(64) NOT NULL,
    outcome nvarchar(32) NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    redacted_metadata nvarchar(1000) NULL
);
CREATE INDEX ix_security_events_user_time ON security_events(user_id, created_at DESC);
CREATE INDEX ix_security_events_time ON security_events(created_at);

CREATE TABLE contact_messages (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    name nvarchar(100) NOT NULL,
    email nvarchar(254) NOT NULL,
    subject nvarchar(150) NOT NULL,
    message nvarchar(4000) NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    status nvarchar(20) NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'REVIEWED', 'CLOSED'))
);
CREATE INDEX ix_contact_status_time ON contact_messages(status, created_at DESC);
