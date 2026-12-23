CREATE TABLE dbo.workflow_versions (
    workflow_id uniqueidentifier NOT NULL REFERENCES dbo.workflows(id),
    version_number bigint NOT NULL,
    draft_revision bigint NOT NULL,
    label nvarchar(120) NOT NULL,
    description nvarchar(500) NOT NULL,
    definition_json nvarchar(max) NOT NULL CHECK (ISJSON(definition_json)=1),
    created_by uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    published bit NOT NULL,
    PRIMARY KEY(workflow_id,version_number)
);

ALTER TABLE dbo.workflows ADD published_version bigint NULL;
GO
ALTER TABLE dbo.workflows ADD FOREIGN KEY(id,published_version)
    REFERENCES dbo.workflow_versions(workflow_id,version_number);

INSERT INTO dbo.workflow_versions(workflow_id,version_number,draft_revision,label,description,definition_json,created_by,published)
SELECT id,1,version,N'Initial publication',N'Publication carried forward from the previous release.',
    definition_json,COALESCE(definition_saved_by,owner_user_id),1
FROM dbo.workflows WHERE lifecycle_status='PUBLISHED';

UPDATE dbo.workflows SET published_version=1 WHERE lifecycle_status='PUBLISHED';
