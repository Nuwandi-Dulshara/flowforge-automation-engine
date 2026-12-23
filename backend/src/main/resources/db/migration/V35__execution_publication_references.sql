ALTER TABLE dbo.executions ADD workflow_publication bigint NULL;
GO
ALTER TABLE dbo.executions ADD CONSTRAINT fk_executions_workflow_publication
    FOREIGN KEY(workflow_id,workflow_publication) REFERENCES dbo.workflow_versions(workflow_id,version_number);
