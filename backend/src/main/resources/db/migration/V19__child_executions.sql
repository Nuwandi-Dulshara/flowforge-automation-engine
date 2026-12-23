ALTER TABLE dbo.executions DROP CONSTRAINT ck_executions_status;
ALTER TABLE dbo.executions ADD CONSTRAINT ck_executions_status CHECK (
    status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','CANCELLED',
        'SUCCESS','FAILED','TIMED_OUT','WAITING_CHILD')
);
ALTER TABLE dbo.executions ADD
    parent_execution_id uniqueidentifier NULL REFERENCES dbo.executions(id),
    blocking_child_id uniqueidentifier NULL REFERENCES dbo.executions(id);
GO
CREATE INDEX ix_executions_parent ON dbo.executions(parent_execution_id)
    WHERE parent_execution_id IS NOT NULL;
