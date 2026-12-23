ALTER TABLE dbo.executions DROP CONSTRAINT ck_executions_status;
ALTER TABLE dbo.executions ADD CONSTRAINT ck_executions_status CHECK (
    status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','CANCELLED',
        'SUCCESS','FAILED','TIMED_OUT','WAITING_CHILD','WAITING_PARALLEL','RETRY_WAITING')
);
ALTER TABLE dbo.executions ADD next_attempt_at datetime2(7) NULL;

CREATE TABLE dbo.execution_attempts (
    execution_id uniqueidentifier NOT NULL REFERENCES dbo.executions(id),
    step_index int NOT NULL,
    attempt_number int NOT NULL CHECK (attempt_number > 0),
    status varchar(12) NOT NULL CHECK (status IN ('RUNNING','SUCCESS','FAILED','INTERRUPTED','CANCELLED','TIMED_OUT')),
    error_code varchar(40) NULL,
    started_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    finished_at datetime2(7) NULL,
    PRIMARY KEY(execution_id,step_index,attempt_number)
);
