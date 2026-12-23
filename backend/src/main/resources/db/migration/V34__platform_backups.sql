CREATE TABLE dbo.platform_backups (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    requested_by uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    status varchar(16) NOT NULL CHECK(status IN ('QUEUED','RUNNING','VERIFIED','FAILED')),
    requested_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    started_at datetime2(7) NULL,
    finished_at datetime2(7) NULL
);
CREATE INDEX ix_platform_backups_pending ON dbo.platform_backups(status,requested_at,id);
CREATE UNIQUE INDEX ux_platform_backups_running ON dbo.platform_backups(status) WHERE status='RUNNING';
