CREATE TABLE dbo.integration_credentials (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    name nvarchar(120) NOT NULL,
    credential_type varchar(24) NOT NULL,
    secret_ciphertext varbinary(max) NOT NULL,
    key_version int NOT NULL CHECK (key_version > 0),
    enabled bit NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE UNIQUE INDEX ux_integration_credentials_workspace_name
    ON dbo.integration_credentials(workspace_id, name);
