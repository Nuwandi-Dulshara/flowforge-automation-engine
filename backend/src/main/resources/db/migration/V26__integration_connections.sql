CREATE TABLE dbo.integration_connections (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    name nvarchar(120) NOT NULL,
    category nvarchar(80) NOT NULL,
    base_url nvarchar(2048) NOT NULL,
    auth_mode varchar(24) NOT NULL,
    credential_id uniqueidentifier NULL,
    enabled bit NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    last_success_at datetime2(7) NULL,
    last_failure_at datetime2(7) NULL
);
CREATE UNIQUE INDEX ux_integration_connections_name ON dbo.integration_connections(workspace_id,name);
