CREATE TABLE executions (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    workflow_id uniqueidentifier NOT NULL REFERENCES workflows(id),
    workflow_revision bigint NOT NULL,
    workflow_snapshot_encrypted varbinary(max) NOT NULL,
    triggered_by uniqueidentifier NOT NULL REFERENCES users(id),
    idempotency_key varchar(128) COLLATE Latin1_General_100_BIN2 NULL,
    status varchar(16) NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCESS','FAILED','CANCELLED')),
    input_encrypted varbinary(max) NOT NULL,
    output_encrypted varbinary(max) NULL,
    error_message nvarchar(500) NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    started_at datetime2(7) NULL,
    finished_at datetime2(7) NULL
);
CREATE UNIQUE INDEX ux_execution_idempotency
    ON executions(workspace_id,workflow_id,triggered_by,idempotency_key)
    WHERE idempotency_key IS NOT NULL;
CREATE INDEX ix_execution_queue ON executions(status,created_at,id);
CREATE INDEX ix_execution_history ON executions(workspace_id,workflow_id,created_at DESC,id DESC);

CREATE TABLE node_executions (
    execution_id uniqueidentifier NOT NULL REFERENCES executions(id),
    step_index int NOT NULL,
    node_id nvarchar(150) NOT NULL,
    node_name nvarchar(150) NOT NULL,
    node_type varchar(64) NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('SUCCESS','SKIPPED','FAILED')),
    output_encrypted varbinary(max) NULL,
    message_encrypted varbinary(max) NULL,
    finished_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY (execution_id,step_index)
);
