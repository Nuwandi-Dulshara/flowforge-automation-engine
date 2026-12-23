ALTER TABLE dbo.executions ADD lease_token uniqueidentifier NULL, lease_until datetime2(7) NULL;
GO
ALTER TABLE dbo.executions ADD CONSTRAINT ck_execution_lease CHECK (
    (lease_token IS NULL AND lease_until IS NULL) OR (lease_token IS NOT NULL AND lease_until IS NOT NULL)
);
