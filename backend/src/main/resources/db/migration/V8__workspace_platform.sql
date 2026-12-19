CREATE TABLE workspaces (
    id uniqueidentifier PRIMARY KEY,
    name nvarchar(120) NOT NULL,
    description nvarchar(2000) NOT NULL,
    owner_user_id uniqueidentifier NOT NULL REFERENCES users(id),
    accent_colour varchar(7) NOT NULL,
    archived_at datetime2(7) NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    version bigint NOT NULL DEFAULT 0
);
CREATE TABLE workspace_members (
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    role varchar(24) NOT NULL CHECK (role IN ('ADMIN','DEVELOPER','OPERATOR','VIEWER')),
    joined_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY (workspace_id, user_id)
);
CREATE INDEX ix_workspace_members_user ON workspace_members(user_id, workspace_id);
CREATE TABLE workspace_activity (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    actor_user_id uniqueidentifier NOT NULL REFERENCES users(id),
    action varchar(45) NOT NULL,
    target_type varchar(20) NOT NULL,
    target_id uniqueidentifier NOT NULL,
    audience_user_id uniqueidentifier NULL REFERENCES users(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_workspace_activity_recent ON workspace_activity(workspace_id, created_at DESC, id DESC);
CREATE TABLE workspace_invitations (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    email_normalized nvarchar(254) COLLATE Latin1_General_100_BIN2 NOT NULL,
    role varchar(24) NOT NULL CHECK (role IN ('ADMIN','DEVELOPER','OPERATOR','VIEWER')),
    token_hash binary(32) NOT NULL UNIQUE,
    status varchar(12) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','REVOKED','EXPIRED')),
    expires_at datetime2(7) NOT NULL,
    invited_by uniqueidentifier NOT NULL REFERENCES users(id),
    accepted_at datetime2(7) NULL,
    sent_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);
CREATE INDEX ix_workspace_invitations_workspace ON workspace_invitations(workspace_id, sent_at);
CREATE UNIQUE INDEX ux_workspace_pending_invitation ON workspace_invitations(workspace_id, email_normalized) WHERE status = 'PENDING';
CREATE TABLE dashboard_preferences (
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    preferences_json nvarchar(max) NOT NULL CHECK (ISJSON(preferences_json) = 1),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY (user_id, workspace_id)
);
