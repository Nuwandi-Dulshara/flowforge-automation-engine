CREATE TABLE dbo.integration_email_templates (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    name nvarchar(120) NOT NULL,
    subject nvarchar(240) NOT NULL,
    body nvarchar(max) NOT NULL,
    content_type varchar(16) NOT NULL,
    version bigint NOT NULL DEFAULT 1
);
CREATE UNIQUE INDEX ux_integration_email_template_name ON dbo.integration_email_templates(workspace_id,name);

CREATE TABLE dbo.integration_notification_preferences (
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    user_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    notify_success bit NOT NULL,
    notify_failure bit NOT NULL,
    PRIMARY KEY(workspace_id,user_id)
);

CREATE TABLE dbo.integration_notifications (
    execution_id uniqueidentifier NOT NULL REFERENCES dbo.executions(id),
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    user_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    status varchar(16) NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    read_at datetime2(7) NULL,
    PRIMARY KEY(execution_id,user_id)
);
CREATE INDEX ix_integration_notifications_user ON dbo.integration_notifications(workspace_id,user_id,created_at DESC);
