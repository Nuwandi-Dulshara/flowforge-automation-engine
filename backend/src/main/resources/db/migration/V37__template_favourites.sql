CREATE TABLE dbo.workflow_template_favourites (
    template_id uniqueidentifier NOT NULL REFERENCES dbo.workflow_templates(id),
    user_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    PRIMARY KEY(template_id,user_id)
);
