CREATE TABLE dbo.platform_execution_settings (
    id int NOT NULL PRIMARY KEY CHECK(id=1),
    maintenance bit NOT NULL,
    workspace_queue_limit int NOT NULL CHECK(workspace_queue_limit BETWEEN 1 AND 1000),
    revision bigint NOT NULL,
    updated_by uniqueidentifier NULL REFERENCES dbo.users(id),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
INSERT INTO dbo.platform_execution_settings(id,maintenance,workspace_queue_limit,revision)
VALUES(1,0,100,0);

CREATE TABLE dbo.platform_settings_audit (
    id bigint IDENTITY PRIMARY KEY,
    actor_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    maintenance bit NOT NULL,
    workspace_queue_limit int NOT NULL,
    revision bigint NOT NULL,
    changed_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
