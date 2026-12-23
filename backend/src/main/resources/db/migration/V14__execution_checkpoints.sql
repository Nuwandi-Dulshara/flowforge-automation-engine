DECLARE @status_constraint sysname;
SELECT @status_constraint = name
FROM sys.check_constraints
WHERE parent_object_id = OBJECT_ID(N'dbo.executions') AND parent_column_id = COLUMNPROPERTY(
    OBJECT_ID(N'dbo.executions'), N'status', 'ColumnId');
IF @status_constraint IS NOT NULL
BEGIN
    DECLARE @drop_status nvarchar(max) = N'ALTER TABLE dbo.executions DROP CONSTRAINT ' + QUOTENAME(@status_constraint);
    EXEC sys.sp_executesql @drop_status;
END;
ALTER TABLE dbo.executions ADD CONSTRAINT ck_executions_status CHECK (
    status IN ('QUEUED','RUNNING','PAUSE_REQUESTED','PAUSED','CANCEL_REQUESTED','CANCELLED','SUCCESS','FAILED')
);

CREATE TABLE execution_checkpoints (
    execution_id uniqueidentifier PRIMARY KEY REFERENCES executions(id),
    checkpoint_version int NOT NULL CHECK (checkpoint_version > 0),
    encrypted_context varbinary(max) NOT NULL,
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
