CREATE TABLE execution_events (
    event_sequence bigint IDENTITY(1, 1) PRIMARY KEY,
    execution_id uniqueidentifier NOT NULL REFERENCES dbo.executions(id),
    event_type varchar(40) NOT NULL,
    safe_event_data nvarchar(1024) NOT NULL CHECK (ISJSON(safe_event_data) = 1),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_execution_events_replay ON execution_events(execution_id,event_sequence)
    INCLUDE (event_type,safe_event_data);
