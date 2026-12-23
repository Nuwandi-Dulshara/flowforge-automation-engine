CREATE INDEX ix_execution_events_retention ON dbo.execution_events(created_at,event_sequence);
