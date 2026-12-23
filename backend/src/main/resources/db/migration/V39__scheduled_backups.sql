ALTER TABLE dbo.platform_backups ADD
    scheduled_date date NULL,
    file_expired_at datetime2(7) NULL;
GO
ALTER TABLE dbo.platform_backups ALTER COLUMN requested_by uniqueidentifier NULL;
ALTER TABLE dbo.platform_backups ADD CONSTRAINT ck_platform_backups_source CHECK (
    (requested_by IS NOT NULL AND scheduled_date IS NULL) OR
    (requested_by IS NULL AND scheduled_date IS NOT NULL)
);
CREATE UNIQUE INDEX ux_platform_backups_schedule ON dbo.platform_backups(scheduled_date)
    WHERE scheduled_date IS NOT NULL;
