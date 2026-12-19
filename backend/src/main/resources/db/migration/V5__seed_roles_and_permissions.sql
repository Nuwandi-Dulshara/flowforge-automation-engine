INSERT INTO roles (id, code, name, scope)
SELECT NEWID(), seed.code, seed.name, seed.scope
FROM (VALUES
    ('SUPER_ADMIN', 'Super Admin', 'PLATFORM'),
    ('WORKSPACE_ADMIN', 'Workspace Admin', 'WORKSPACE'),
    ('WORKFLOW_DEVELOPER', 'Workflow Developer', 'WORKSPACE'),
    ('OPERATOR', 'Operator', 'WORKSPACE'),
    ('VIEWER', 'Viewer', 'WORKSPACE')
) AS seed(code, name, scope)
WHERE NOT EXISTS (SELECT 1 FROM roles WHERE roles.code = seed.code);

INSERT INTO permissions (id, code, description)
SELECT NEWID(), seed.code, seed.description
FROM (VALUES
    ('PLATFORM_USERS_MANAGE', 'List and manage platform user accounts'),
    ('WORKSPACE_MANAGE', 'Manage workspace settings and membership'),
    ('WORKFLOW_PUBLISH', 'Create, edit and publish workflows'),
    ('WORKFLOW_EXECUTE', 'Execute, monitor and retry workflows'),
    ('WORKSPACE_READ', 'Read workspace resources')
) AS seed(code, description)
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE permissions.code = seed.code);

INSERT INTO role_permissions (role_id, permission_id)
SELECT roles.id, permissions.id
FROM (VALUES
    ('SUPER_ADMIN', 'PLATFORM_USERS_MANAGE'),
    ('WORKSPACE_ADMIN', 'WORKSPACE_MANAGE'),
    ('WORKSPACE_ADMIN', 'WORKSPACE_READ'),
    ('WORKFLOW_DEVELOPER', 'WORKFLOW_PUBLISH'),
    ('WORKFLOW_DEVELOPER', 'WORKSPACE_READ'),
    ('OPERATOR', 'WORKFLOW_EXECUTE'),
    ('OPERATOR', 'WORKSPACE_READ'),
    ('VIEWER', 'WORKSPACE_READ')
) AS seed(role_code, permission_code)
JOIN roles ON roles.code = seed.role_code
JOIN permissions ON permissions.code = seed.permission_code
WHERE NOT EXISTS (
    SELECT 1 FROM role_permissions
    WHERE role_permissions.role_id = roles.id AND role_permissions.permission_id = permissions.id
);
