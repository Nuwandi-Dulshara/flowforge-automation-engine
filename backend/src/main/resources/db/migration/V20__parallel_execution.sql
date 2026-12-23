ALTER TABLE dbo.executions DROP CONSTRAINT ck_executions_status;
ALTER TABLE dbo.executions ADD CONSTRAINT ck_executions_status CHECK (
    status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','CANCELLED',
        'SUCCESS','FAILED','TIMED_OUT','WAITING_CHILD','WAITING_PARALLEL')
);
ALTER TABLE dbo.executions ADD parent_parallel_step int NULL, parallel_step int NULL, fail_fast bit NULL;
GO
CREATE INDEX ix_executions_parallel_group ON dbo.executions(parent_execution_id,parent_parallel_step)
    INCLUDE (status) WHERE parent_parallel_step IS NOT NULL;
