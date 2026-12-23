ALTER TABLE dbo.executions DROP CONSTRAINT ck_executions_status;
ALTER TABLE dbo.executions ADD CONSTRAINT ck_executions_status CHECK (
    status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','CANCELLED','SUCCESS','FAILED','TIMED_OUT')
);
ALTER TABLE dbo.executions ADD
    retry_of_execution_id uniqueidentifier NULL REFERENCES dbo.executions(id),
    timeout_seconds int NOT NULL CONSTRAINT df_executions_timeout_seconds DEFAULT 300
        CHECK (timeout_seconds BETWEEN 1 AND 86400);
GO
CREATE UNIQUE INDEX ux_execution_retry ON dbo.executions(retry_of_execution_id)
    WHERE retry_of_execution_id IS NOT NULL;

CREATE TABLE dbo.execution_dead_letters (
    execution_id uniqueidentifier PRIMARY KEY REFERENCES dbo.executions(id),
    resolution_status varchar(12) NOT NULL DEFAULT 'OPEN' CHECK (resolution_status IN ('OPEN','RETRIED','RESOLVED')),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    resolved_at datetime2(7) NULL,
    resolved_by uniqueidentifier NULL REFERENCES dbo.users(id)
);
