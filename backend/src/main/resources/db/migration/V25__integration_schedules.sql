CREATE TABLE dbo.integration_schedules (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    workflow_id uniqueidentifier NOT NULL REFERENCES dbo.workflows(id),
    actor_id uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    name nvarchar(120) NOT NULL,
    schedule_type varchar(10) NOT NULL,
    cron_expression varchar(120) NULL,
    interval_seconds int NULL,
    time_zone varchar(80) NOT NULL,
    starts_at datetime2(7) NOT NULL,
    next_run_at datetime2(7) NULL,
    last_execution_id uniqueidentifier NULL,
    last_status varchar(16) NULL,
    enabled bit NOT NULL,
    version bigint NOT NULL DEFAULT 1
);
CREATE INDEX ix_integration_schedules_due ON dbo.integration_schedules(next_run_at,id)
    INCLUDE (workspace_id) WHERE enabled=1 AND next_run_at IS NOT NULL;
CREATE INDEX ix_integration_schedules_workspace ON dbo.integration_schedules(workspace_id,name,id);

CREATE TABLE dbo.integration_schedule_runs (
    schedule_id uniqueidentifier NOT NULL REFERENCES dbo.integration_schedules(id),
    scheduled_at datetime2(7) NOT NULL,
    execution_id uniqueidentifier NULL,
    status varchar(16) NOT NULL,
    PRIMARY KEY(schedule_id,scheduled_at)
);
