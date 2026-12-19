CREATE TABLE workflow_collaborators (
    workspace_id uniqueidentifier NOT NULL,
    workflow_id uniqueidentifier NOT NULL,
    user_id uniqueidentifier NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY (workspace_id, workflow_id, user_id),
    FOREIGN KEY (workspace_id, workflow_id) REFERENCES workflows(workspace_id, id),
    FOREIGN KEY (workspace_id, user_id) REFERENCES workspace_members(workspace_id, user_id)
);
CREATE INDEX ix_workflow_collaborators_member ON workflow_collaborators(workspace_id, user_id, workflow_id);
