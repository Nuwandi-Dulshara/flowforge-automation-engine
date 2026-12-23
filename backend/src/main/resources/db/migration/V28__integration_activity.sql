ALTER TABLE dbo.integration_webhooks ADD deleted_at datetime2(7) NULL;
ALTER TABLE dbo.integration_schedules ADD deleted_at datetime2(7) NULL;

CREATE TABLE dbo.integration_connection_attempts (
    id bigint IDENTITY PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    connection_id uniqueidentifier NOT NULL,
    successful bit NOT NULL,
    status_code int NULL,
    error_code varchar(40) NULL,
    duration_ms bigint NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_integration_connection_attempts ON dbo.integration_connection_attempts(workspace_id,connection_id,id DESC);
