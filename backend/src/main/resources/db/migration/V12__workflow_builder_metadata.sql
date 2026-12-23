ALTER TABLE workflows ADD definition_saved_at datetime2(7) NULL,
    definition_saved_by uniqueidentifier NULL REFERENCES users(id);

DECLARE @definition_limit sysname;
SELECT @definition_limit = name FROM sys.check_constraints
WHERE parent_object_id = OBJECT_ID(N'dbo.workflows')
  AND definition LIKE N'%DATALENGTH%definition_json%';
IF @definition_limit IS NOT NULL
BEGIN
    DECLARE @drop_limit nvarchar(max) = N'ALTER TABLE dbo.workflows DROP CONSTRAINT ' + QUOTENAME(@definition_limit);
    EXEC sys.sp_executesql @drop_limit;
END;
ALTER TABLE workflows ADD CONSTRAINT ck_workflows_builder_definition
    CHECK (ISJSON(definition_json) = 1 AND DATALENGTH(definition_json) <= 4194304);
