# FlowForge Phase 1 API

The base path is `/api/v1`. Development OpenAPI is available at `/v3/api-docs` and Swagger UI at `/swagger-ui/index.html`. Health at `/actuator/health` exposes a minimal status.

Use JSON with `Content-Type: application/json`. Upload the avatar as multipart form data using the `file` part. Errors use problem details with `status`, `code`, `message`, `fieldErrors` and `correlationId`. Match the correlation ID with `X-Correlation-ID` in structured logs. CORS and transport-level rejections may use the server’s generic response.

| Method and path | Behavior |
| --- | --- |
| GET /public/status | Application status |
| POST /public/contact | Validate, throttle and persist a contact message |
| GET /auth/csrf | Create or return a CSRF token for browser cookie operations |
| POST /auth/register | Register a pending account and queue verification |
| POST /auth/verify-email | Consume a verification token |
| POST /auth/resend-verification | Queue verification if eligible and respond generically |
| POST /auth/login | Issue session or return pending MFA challenge |
| POST /auth/mfa/challenge | Prove possession of a TOTP or recovery code |
| POST /auth/refresh | Rotate refresh cookie and issue access token |
| POST /auth/logout | Revoke the refresh family and clear cookie |
| POST /auth/logout-all | Revoke all sessions for the bearer account |
| POST /auth/forgot-password | Queue recovery if eligible and respond generically |
| POST /auth/reset-password | Consume reset token, update password and revoke sessions |
| GET /users/me | Safe profile of caller |
| PATCH /users/me | Update display name |
| GET /users/me/avatar | Read caller’s uploaded image |
| POST /users/me/avatar | Validate, sanitize and store PNG or JPEG |
| DELETE /users/me/avatar | Remove caller’s image |
| POST /users/me/change-password | Check current password and revoke sessions after updating |
| GET /users/me/sessions | Active refresh-session families |
| DELETE /users/me/sessions/{id} | Revoke a caller-owned family |
| GET /users/me/login-history | Paginated sign-in results |
| GET /users/me/mfa | MFA enrollment status |
| POST /users/me/mfa/setup | Start enrollment with current password |
| POST /users/me/mfa/confirm | Enable MFA with an authenticator code and return recovery codes |
| POST /users/me/mfa/disable | Disable MFA with current password and a fresh code |
| POST /users/me/mfa/recovery-codes | Replace recovery codes with current password and a fresh code |
| GET /users/me/security-events | Paginated account security activity |
| GET /admin/users | List platform users with Super Admin permission |
| PATCH /admin/users/{id}/status | Activate or deactivate user with Super Admin permission |

Login, login challenge, refresh and cookie logout require the CSRF cookie and matching `X-CSRF-TOKEN` header. Call `GET /auth/csrf` first, retain cookies and use the token returned in the JSON response. Authenticated account and admin operations use an `Authorization: Bearer` header. History and admin list pagination use `page` and `size`, with defaults of 0 and 25.

A pending login HTTP 202 returns only `challengeId`. Successful login and refresh return `accessToken`, `expiresAt` and `user`. Refresh credentials arrive through the `flowforge_refresh` HttpOnly cookie at `/api/v1/auth`. With remember-me selected, the cookie persists for the remaining session lifetime. The server returns 401 for invalid sessions and 403 for authenticated requests missing the required permission.

## Bruno

Open [the collection](bruno) and select the Local environment. Fill the local email and secret values through the Bruno UI. Enable the cookie jar, run **CSRF**, then run **Login** after verification. The collection captures session and challenge identifiers in runtime variables. Set `sessionId` and `userId` from list responses and set `avatarFile` to a local PNG or JPEG for upload. Get verification and reset tokens from the local capture inbox. Always use isolated test accounts for status-change and revocation requests.

## Phase 2 workspace API

All routes below use `/api/v1`. `W` means `/workspaces/{workspace}`. Every route requires a bearer access token from the existing authentication flow.

| Method | Route | Description |
| --- | --- | --- |
| GET, POST | `/workspaces` | List memberships, create a workspace with the caller as owner and admin |
| GET, PATCH | `W` | Read or update workspace metadata |
| POST | `W/archive`, `W/restore`, `W/transfer-ownership` | Change workspace lifecycle or transfer to an existing eligible member |
| GET | `W/members?q=` | Search workspace members |
| PATCH, DELETE | `W/members/{id}` | Change role or remove a member |
| GET, POST | `W/invitations` | List or send invitations |
| POST, DELETE | `W/invitations/{id}/resend`, `W/invitations/{id}` | Rotate and resend a token, or revoke the invitation |
| POST | `/invitations/accept` | Accept with a matching verified account and a single-use token |
| GET, POST, DELETE | `W/logo` | Read, upload as multipart `image`, or remove the workspace logo |
| GET | `W/dashboard?days=30`, `W/activity?days=30` | Scoped inventory and date-filtered activity |
| GET, PUT | `W/dashboard/preferences` | Read or replace ordered widgets and optional IANA `timeZone` |
| GET, POST | `W/workflows` | List or create drafts |
| GET, PATCH, DELETE | `W/workflows/{id}` | Read, edit, or move workflow to Trash |
| POST | `W/workflows/{id}/duplicate`, `/restore`, `/deactivate` | Transition or duplicate a workflow |
| POST | `W/workflows/{id}/publish`, `/activate` | Validate the request and return a conflict until graph validation is available |
| GET, POST | `W/folders`, `W/tags` | List and create |
| PATCH, DELETE | `W/folders/{id}`, `W/tags/{id}` | Update or delete a folder or tag |
| PUT | `W/workflows/{id}/tags` | Replace the workflow's tags |
| GET | `W/workflows/{id}/collaborators` | List explicit collaborators as the workflow owner |
| PUT, DELETE | `W/workflows/{id}/collaborators/{user}` | Grant or revoke a member's private access as the owner |
| GET | `W/favourites` | List the caller's visible favourites |
| PUT, DELETE | `W/favourites/{id}` | Set or remove a personal favourite idempotently |

Workspace roles are `ADMIN`, `DEVELOPER`, `OPERATOR` and `VIEWER`. Platform roles do not grant workspace access. Shared workflows are visible to members. Private workflows require ownership or an explicit grant, and write operations also require an authoring role. Workspace lifecycle and membership changes take effect on subsequent requests. Archived workspaces are read-only apart from administrative restore.

Workflow and favourites lists support `q`, `status`, `active`, `category`, `folderId`, `ownerId`, `tagIds`, `page`, `size` and `sort`. All selected tags must match. Workflows additionally accepts `deleted=true` for Trash. Pages are zero-indexed, default to 20 and cap at 100. Sort accepts `updated`, `oldest` and `name` with ID as the tie-breaker. Edit bodies carry `version`. Delete, restore and deactivate take it as a query parameter. Stale writes return HTTP 409. Cross-workspace and invisible resources return 404, while role-denied operations return 403.

A new workflow starts with schema version 1 and an empty graph. Workflow inventory counts are current, and `days` applies to activity. The activity endpoint accepts a type filter such as member or invitation. Execution analytics and schedules return JSON null until their modules exist.
