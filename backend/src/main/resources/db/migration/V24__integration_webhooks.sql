CREATE TABLE dbo.integration_webhooks (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    workflow_id uniqueidentifier NOT NULL REFERENCES dbo.workflows(id),
    actor_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    name nvarchar(120) NOT NULL,
    hook_key varchar(48) COLLATE Latin1_General_100_BIN2 NOT NULL UNIQUE,
    auth_mode varchar(16) NOT NULL,
    credential_id uniqueidentifier NULL,
    http_method varchar(8) NOT NULL,
    enabled bit NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_integration_webhooks_workspace ON dbo.integration_webhooks(workspace_id,created_at DESC);

CREATE TABLE dbo.integration_webhook_events (
    webhook_id uniqueidentifier NOT NULL REFERENCES dbo.integration_webhooks(id),
    event_id varchar(128) COLLATE Latin1_General_100_BIN2 NOT NULL,
    execution_id uniqueidentifier NOT NULL,
    received_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY(webhook_id,event_id)
);
CREATE INDEX ix_integration_webhook_events_received ON dbo.integration_webhook_events(webhook_id,received_at DESC);
