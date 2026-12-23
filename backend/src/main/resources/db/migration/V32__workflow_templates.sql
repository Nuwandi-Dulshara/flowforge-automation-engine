CREATE TABLE dbo.workflow_templates (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    author_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    name nvarchar(120) NOT NULL,
    description nvarchar(500) NOT NULL,
    category nvarchar(80) NOT NULL,
    definition_json nvarchar(max) NOT NULL CHECK (ISJSON(definition_json)=1),
    published bit NOT NULL DEFAULT 0,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_workflow_templates_workspace ON dbo.workflow_templates(workspace_id,published,created_at DESC);

CREATE TABLE dbo.workflow_template_installations (
    workflow_id uniqueidentifier NOT NULL PRIMARY KEY REFERENCES dbo.workflows(id),
    template_id uniqueidentifier NOT NULL REFERENCES dbo.workflow_templates(id),
    installed_by uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    installed_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_workflow_template_installations_template ON dbo.workflow_template_installations(template_id);
