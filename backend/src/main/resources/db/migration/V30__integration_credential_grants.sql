CREATE UNIQUE INDEX ux_integration_credentials_workspace_id ON dbo.integration_credentials(workspace_id,id);

CREATE TABLE dbo.integration_credential_grants (
    workspace_id uniqueidentifier NOT NULL,
    credential_id uniqueidentifier NOT NULL,
    user_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    granted_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY(workspace_id,credential_id,user_id),
    FOREIGN KEY (workspace_id,credential_id) REFERENCES dbo.integration_credentials(workspace_id,id) ON DELETE CASCADE
);
CREATE INDEX ix_integration_credential_grants_user ON dbo.integration_credential_grants(workspace_id,user_id,credential_id);
