# FlowForge — Phase 1: Project Foundation

> Design. Connect. Automate.

## 1. Instructions for the coding assistant

Act as a senior Java, Spring Boot and React full-stack engineer and UI/UX designer. Implement Phase 1 of FlowForge as a working, maintainable application, not merely a demonstration. Inspect existing files before modifying them. Preserve working functionality. Implement in milestone order, run tests after each milestone, and document actual results. Do not claim unfinished functionality is complete. Use free local development tools and VS Code. Avoid microservices, mandatory Docker, paid APIs and local AI models in this phase.

**Repository:** `FlowForge-Workflow-Automation-Platform`  
**Architecture:** Modular monolith with REST API  
**Roadmap estimate:** 1–2 weeks (actual time depends on experience and security requirements).

## 2. Scope

- [ ] Set up Java, Spring Boot and Maven.
- [ ] Set up React, TypeScript and Vite.
- [ ] Configure SQL Server Express and Flyway.
- [ ] Create the design system and public landing page.
- [ ] Implement authentication and role-based access control (RBAC).

Phase 2 owns the full dashboard, sidebar, workspace management and workflow CRUD. Phase 1 may provide a minimal protected welcome screen to verify authentication. Do not implement the workflow engine, Lua runtime, scheduling, integrations or workflow editor yet. Landing-page previews of these features must be clearly labelled as previews.

## 3. Technology stack

| Layer | Technology |
|---|---|
| Backend | Java 21 (Eclipse Temurin), Spring Boot, Maven Wrapper |
| API | Spring MVC, Bean Validation, Springdoc OpenAPI |
| Persistence | Spring Data JPA, Hibernate, Microsoft JDBC, SQL Server Express, T-SQL |
| Migration | Flyway Community with SQL Server support |
| Security | Spring Security, JWT |
| Frontend | React, TypeScript, Vite |
| UI | Tailwind CSS, shadcn/ui, Lucide React, Motion for React, Sonner |
| State and forms | Zustand, TanStack Query, React Hook Form, Zod |
| Testing | JUnit, Mockito, Vitest, Playwright, Bruno |
| Monitoring | Spring Boot Actuator |
| Tools | VS Code, Git, GitHub, SSMS, PowerShell, Azure Boards (optional) |

Use mutually compatible stable dependency versions, pin them in the build files and commit the npm lockfile. Record the selected versions in README. Defer React Flow, Monaco, LuaJ, Quartz and Recharts until needed, unless a lightweight static preview requires them. Do not add unnecessary dependencies.

## 4. Local development prerequisites

Install JDK 21, a supported Node.js LTS release compatible with Vite, Git, VS Code, SQL Server Express and SSMS. Suggested VS Code extensions: Extension Pack for Java, Spring Boot Extension Pack, ESLint, Prettier and Tailwind CSS IntelliSense.

Verify `java -version`, `node -v`, `npm -v`, and `git --version`. Use Maven Wrapper rather than requiring a global Maven installation. Configure SQL Server TCP/IP and a dedicated development database and login. Do not use the `sa` account for the application. Record actual instance and port in local configuration.

## 5. Repository structure

```text
FlowForge-Workflow-Automation-Platform/
├── backend/
│   ├── pom.xml
│   ├── mvnw
│   ├── mvnw.cmd
│   └── src/
│       ├── main/
│       │   ├── java/com/flowforge/
│       │   │   ├── FlowForgeApplication.java
│       │   │   ├── common/          # errors, response conventions
│       │   │   ├── config/          # security, CORS, OpenAPI
│       │   │   ├── auth/            # controller, service, DTOs, tokens
│       │   │   ├── user/            # entity, repository, service, API
│       │   │   ├── security/        # JWT, permissions, filters
│       │   │   ├── audit/           # authentication security events
│       │   │   └── contact/         # public contact submission
│       │   └── resources/
│       │       ├── application.yml
│       │       ├── application-dev.yml
│       │       └── db/migration/
│       └── test/
├── frontend/
│   ├── src/
│   │   ├── app/                    # router and providers
│   │   ├── components/ui/
│   │   ├── components/layout/
│   │   ├── features/auth/
│   │   ├── features/profile/
│   │   ├── pages/public/
│   │   ├── pages/protected/
│   │   ├── hooks/
│   │   ├── lib/                    # API client and utilities
│   │   ├── stores/
│   │   ├── styles/
│   │   └── types/
│   ├── public/
│   ├── package.json
│   └── .env.example
├── scripts/                        # local PowerShell helpers
├── docs/
├── .gitignore
├── .env.example
└── README.md
```

Organise backend by feature; separate controllers, DTOs, services and repositories inside each feature. Never expose JPA entities directly from controllers. Use constructor injection, transactions at service boundaries, typed DTOs and consistent naming. Avoid speculative abstractions.

## 6. Milestone 1 — Backend setup

Create a Spring Boot Maven application with Web, Validation, Data JPA, Security, Actuator, Microsoft JDBC, Flyway SQL Server support, Springdoc and test dependencies. Add mail support for authentication emails. Select a compatible JWT implementation. Configure development, test and production profiles. Default backend port: 8080.

Implement:

- `GET /api/v1/public/status` returning a minimal application status.
- `GET /actuator/health` with minimal public information; restrict detailed metrics and configuration.
- Swagger UI in development; disable or protect it in production.
- Global exception handling using a consistent problem-details response with status, code, message, field errors and correlation ID.
- Structured logging with sensitive fields redacted; never log passwords, tokens, MFA secrets or reset links.
- Input validation, bounded request sizes and explicit CORS origins.

Acceptance: Maven build and tests pass; application starts with valid database configuration; public status and health endpoints work; invalid input produces consistent errors.

## 7. Milestone 2 — Frontend setup

Create the frontend with `npm create vite@latest frontend -- --template react-ts` if it does not exist. Configure Tailwind and shadcn/ui according to the selected compatible versions. Add React Router, TanStack Query, Zustand, React Hook Form, Zod, Lucide React, Motion and Sonner.

Use TypeScript strict mode, ESLint and Prettier. Create a shared API client, route-level error boundaries, loading states, form controls and theme provider. Default Vite port: 5173. Use a development proxy for `/api` or an explicitly configured API origin. Prefer same-origin deployment later. Never put secrets in `VITE_*` variables.

Routes:

| Route | Access |
|---|---|
| `/` | Public landing page |
| `/login` | Public |
| `/register` | Public |
| `/verify-email` | Public token verification |
| `/forgot-password` | Public |
| `/reset-password` | Public token reset |
| `/mfa-challenge` | Pending authenticated challenge |
| `/app` | Protected welcome screen |
| `/app/profile` | Authenticated user |
| `/app/security` | Authenticated user |
| `/app/admin/users` | Super Admin only |
| `/docs` | Public getting-started information |
| `/403`, unmatched routes | Accessible error screens |

Do not render protected content until session restoration finishes. Redirect unauthenticated users to login and validate any return URL as a local route. Handle 401 and 403 separately. Do not treat client route guards as backend authorization.

## 8. Milestone 3 — SQL Server and Flyway

Create database `FlowForge` and a least-privilege application login. Prefer a separate migration principal for DDL. Use SQL Server Express, not a substitute database for acceptance testing.

Example environment variables (placeholders only):

```dotenv
DB_URL=jdbc:sqlserver://localhost:1433;databaseName=FlowForge;encrypt=true;trustServerCertificate=true
DB_USERNAME=flowforge_app
DB_PASSWORD=REPLACE_LOCALLY
JWT_SIGNING_KEY=REPLACE_WITH_SECURE_KEY
APP_PUBLIC_URL=http://localhost:5173
APP_ALLOWED_ORIGINS=http://localhost:5173
MAIL_HOST=localhost
MAIL_PORT=1025
MAIL_FROM=no-reply@flowforge.test
```

The certificate bypass is for local development only; production must validate certificates. Do not commit real credentials. Spring Boot does not automatically read arbitrary `.env` files: document PowerShell environment loading or IDE launch configuration. Set Hibernate `ddl-auto=validate` and enable Flyway. Disable destructive clean operations. Never modify an already applied migration; add a new migration.

### 8.1 Proposed foundation schema

Use `uniqueidentifier` IDs for domain records, `datetime2` UTC timestamps, `nvarchar` for user text and appropriate foreign keys, unique constraints and indexes. The following extends the source's recommended authentication tables with supporting security tables.

| Table | Essential columns / constraints |
|---|---|
| users | id, email, normalized_email UNIQUE, password_hash, display_name, avatar_key, status, email_verified_at, failed_login_count, locked_until, created_at, updated_at |
| roles | id, code UNIQUE, name, scope |
| permissions | id, code UNIQUE, description |
| user_roles | user_id, role_id; unique pair; platform roles only |
| role_permissions | role_id, permission_id; unique pair |
| refresh_tokens | id, user_id, token_hash UNIQUE, family_id, expires_at, revoked_at, replaced_by_id, created_at, last_used_at |
| login_history | id, user_id nullable, outcome, created_at, limited client metadata |
| email_verification_tokens | id, user_id, token_hash UNIQUE, expires_at, used_at |
| password_reset_tokens | id, user_id, token_hash UNIQUE, expires_at, used_at |
| mfa_credentials | user_id UNIQUE, encrypted_secret, enabled_at, last_accepted_step |
| mfa_recovery_codes | id, user_id, code_hash, used_at |
| user_settings | user_id UNIQUE, theme, timezone, security_notification_preferences |
| security_events | id, user_id nullable, event_type, outcome, created_at, redacted_metadata |
| contact_messages | id, name, email, subject, message, created_at, status |

Add indexes on foreign keys, token expiry, user/session lookups and security-event timestamps. Use transactions for token rotation and single-use operations. Never store raw refresh/reset/verification tokens. Encrypt MFA secrets with a key stored outside the database. Store profile images outside executable paths; persist only safe storage identifiers.

### 8.2 Migration sequence

- `V1__create_users_and_rbac.sql`
- `V2__create_authentication_tokens_and_history.sql`
- `V3__create_mfa_and_user_settings.sql`
- `V4__create_security_events_and_contact_messages.sql`
- `V5__seed_roles_and_permissions.sql`

Seed role definitions idempotently through migrations; do not seed default passwords. Bootstrap the first Super Admin using an explicit, one-time local command with a securely supplied password and verified identity. Never allow public registration to select an administrative role.

Acceptance: migrations succeed on an empty SQL Server database and on restart; constraints reject duplicate normalized emails; integration tests run against a separate test database; no secrets are committed.

## 9. Milestone 4 — Premium colourful design system

### 9.1 Brand tokens

| Token | Hex | Purpose |
|---|---|---|
| Primary purple | #7C3AED | Brand and primary actions |
| Electric blue | #3B82F6 | Links and secondary accents |
| Cyan | #06B6D4 | Automation and data accents |
| Emerald | #10B981 | Success |
| Sunset orange | #F59E0B | Warning |
| Rose pink | #EC4899 | Creative accents |
| Error red | #EF4444 | Errors |
| Dark navy | #0F172A | Dark background |
| Light background | #F8FAFC | Light background |

Use Inter for body, Plus Jakarta Sans for headings and JetBrains Mono for code. Prefer locally hosted licensed font assets or fallback fonts. Create semantic CSS variables for surfaces, foreground, muted text, borders, focus, status and brand gradients. Adjust foreground colours for WCAG AA contrast; never rely on colour alone.

### 9.2 Shared components

Build Button, Input, PasswordInput, Checkbox, Card, Badge, Avatar, Dialog, Dropdown, Tooltip, ThemeToggle, Toast, Skeleton, Spinner, EmptyState, ErrorState and FormField. Include hover, focus-visible, disabled, loading and error states. Use rounded corners, soft shadows, restrained glassmorphism and colourful accents. Support light, dark and system themes; persist non-sensitive theme preference. Avoid flashing and excessive blur.

### 9.3 Public landing page — required sections

| Section | Design and behaviour |
|---|---|
| Navigation | Logo, feature/integration/template links, documentation, login, get started, theme toggle; mobile menu |
| Hero | Purple-blue-cyan gradient, tagline, clear value proposition, primary registration CTA, secondary demo anchor |
| Workflow demonstration | Animated illustrative trigger → condition → action → notification graph; labelled preview |
| Platform introduction | Explain low-code business automation |
| Feature showcase | Colourful cards for builder, Lua, scheduling, integrations, analytics and security; future features labelled planned |
| Integrations | Icon grid of proposed integrations; do not imply live connectivity |
| Templates | Preview onboarding, invoice processing, sales report and inventory alert templates |
| How it works | Design, Connect, Automate steps |
| Business use cases | HR, finance, IT and operations |
| FAQ | Keyboard-accessible accordion; explain local development and planned capabilities accurately |
| Contact | Name, email, subject, message; server-side validation, rate limiting and real persistence |
| Footer | Brand, navigation, documentation and theme controls; no dead links |

Use animated background particles, gradient motion, scroll reveals, staggered card entrances, subtle button glow, animated connection lines and smooth theme changes. Respect `prefers-reduced-motion`, pause expensive off-screen animations and keep mobile performance acceptable. Use semantic landmarks, keyboard navigation, accessible labels, visible focus and responsive layouts at 320px, 768px and 1440px. Avoid horizontal scrolling.

### 9.4 Authentication screens

Use a consistent split-screen desktop layout: colourful brand illustration on one side, clean form card on the other. On mobile, prioritise the form. Provide password visibility, strength guidance, inline validation, meaningful error messages, loading states, success confirmation and accessible MFA input. No fake social-login buttons.

Acceptance: every landing section renders; CTAs and contact submission work; themes persist; keyboard navigation works; mobile and desktop layouts pass visual checks; previews are clearly distinguished from live features.

## 10. Milestone 5 — Authentication and RBAC

### 10.1 Functional requirements

- Registration, email verification and login.
- Secure password hashing (Argon2id or appropriately configured BCrypt; never silently truncate passwords).
- Short-lived JWT access tokens and rotating refresh tokens.
- Remember me: explicit opt-in changes refresh-session persistence and expiry.
- Forgot/reset password with generic responses and expiring single-use tokens.
- TOTP two-factor authentication with recovery codes, enrollment confirmation and disable flow requiring recent authentication.
- Profile editing and validated profile-picture upload/removal.
- Session listing, individual session revocation, logout and logout from all devices.
- Login history, account activation/deactivation, lockout protection and password-strength validation.
- Security activity notifications for password changes, new sessions, MFA changes and suspicious activity.
- Server-side role and permission enforcement.

Use a local SMTP capture service for development email testing (for example Mailpit); document configuration. Production delivery requires a real SMTP service. Do not display verification/reset tokens in application logs.

### 10.2 Roles

| Role | Intended permissions |
|---|---|
| Super Admin | Complete platform access |
| Workspace Admin | Manage workspace, users and settings |
| Workflow Developer | Create, edit and publish workflows |
| Operator | Execute, monitor and retry workflows |
| Viewer | Read-only workspace access |

Workspace-scoped permissions become operational in Phase 2. Define their role codes and permission mappings now, but never grant them globally. In Phase 1 a newly registered user has access only to their own account and protected welcome page. Phase 2 will add workspace membership and scoped role assignment. Enforce ownership and administrative privileges on the server, not through UI visibility alone.

### 10.3 API contract

All paths below use `/api/v1`. Use JSON except multipart avatar upload. Validate DTOs and return appropriate 200/201/202/204, 400, 401, 403, 404, 409 and 429 responses. Public recovery and verification-resend requests must not reveal whether an account exists.

| Method | Endpoint | Access / purpose |
|---|---|---|
| POST | /auth/register | Public registration |
| POST | /auth/verify-email | Public, single-use token |
| POST | /auth/resend-verification | Public, throttled |
| POST | /auth/login | Public, credentials and rememberMe |
| POST | /auth/mfa/challenge | Pending login challenge, TOTP or recovery code |
| POST | /auth/refresh | Valid refresh cookie, rotate token |
| POST | /auth/logout | Revoke current session and clear cookie |
| POST | /auth/logout-all | Authenticated, revoke all sessions |
| POST | /auth/forgot-password | Public, generic response |
| POST | /auth/reset-password | Public, single-use token and new password |
| GET | /users/me | Current user profile |
| PATCH | /users/me | Update allowed profile fields |
| POST | /users/me/avatar | Validated image upload |
| DELETE | /users/me/avatar | Remove own avatar |
| POST | /users/me/change-password | Current password and new password |
| GET | /users/me/sessions | Own sessions |
| DELETE | /users/me/sessions/{id} | Revoke own session |
| GET | /users/me/login-history | Own paginated history |
| POST | /users/me/mfa/setup | Begin enrollment, recent authentication |
| POST | /users/me/mfa/confirm | Confirm enrollment with TOTP |
| POST | /users/me/mfa/disable | Recent authentication and MFA proof |
| POST | /users/me/mfa/recovery-codes | Regenerate codes, recent MFA proof |
| GET | /users/me/security-events | Own paginated security activity |
| GET | /admin/users | Super Admin, paginated |
| PATCH | /admin/users/{id}/status | Super Admin, activate/deactivate |
| POST | /public/contact | Public, validated and throttled |

Example registration request:

```json
{"displayName":"Demo User","email":"demo@example.test","password":"<user-supplied-password>"}
```

Login request includes email, password and rememberMe. A successful non-MFA login returns an access token and expiry with a safe user DTO; a pending MFA login returns only a short-lived challenge identifier, never a usable session. Refresh credentials are delivered through cookies, not JSON.

### 10.4 Security implementation rules

1. Keep access tokens in frontend memory, not localStorage. Store opaque high-entropy refresh tokens in HttpOnly cookies with Secure in HTTPS environments, SameSite and narrowly scoped path. Document local HTTP exceptions. Protect cookie-authenticated endpoints against CSRF with origin validation and appropriate CSRF tokens.
2. Suggested access lifetime: 10 minutes; refresh lifetime: 24 hours without remember-me and 30 days with it. Use a nonpersistent cookie when remember-me is off. Make values configurable. Validate JWT signature, allowed algorithm, issuer, audience and expiry. Use secure keys outside source control.
3. Rotate refresh tokens atomically; detect reuse and revoke the affected family. Coordinate frontend refresh requests to avoid accidental concurrent rotation. Enforce revoked session and disabled account status on protected requests so logout-all and deactivation take effect immediately.
4. Use normalized email uniqueness, strong passwords (suggested minimum 12 characters), generic login failures, rate limiting by account and IP, and temporary lockouts. Avoid permanent denial of service through repeated failed attempts.
5. Generate random single-use verification and reset tokens, store hashes and enforce expiry. Reset password revokes existing sessions. Prevent token leakage through referrers and logs; remove token-bearing URLs from browser history after processing.
6. Encrypt TOTP secrets, hash recovery codes, prevent TOTP replay, throttle challenges and require proof before enrollment becomes active. Never send MFA secrets after setup. Show recovery codes once.
7. Validate uploaded avatar content, size and image dimensions; allow only safe raster formats, re-encode images, use generated filenames and prevent path traversal. Do not accept executable files or SVG uploads.
8. Enforce authorization in Spring Security and service methods. Reject mass assignment, SQL injection, XSS and insecure direct object references. Use parameterized queries, validated DTOs and safe rendering. Configure security headers and HTTPS for production.
9. Audit authentication events, session revocation, MFA changes and account status changes. Redact sensitive data and limit retention. Security email failures must be observable and retryable; do not silently pretend delivery succeeded.
10. Prevent accidental removal/deactivation of the last active Super Admin. Do not expose secrets, internal stack traces or administrative endpoints to ordinary users.

## 11. Testing requirements

| Test layer | Required coverage |
|---|---|
| JUnit / Mockito | Password rules, registration, token expiry/rotation, MFA, lockout, ownership and permission checks |
| Spring integration | Real SQL Server migrations, uniqueness, transactional token use, login, refresh reuse, reset, disabled users, protected endpoints |
| Vitest | Forms, theme, route guards, API error handling, session restoration |
| Playwright | Registration → verification → login → protected page → logout; password reset; MFA enrollment/login; mobile navigation; theme persistence; unauthorized access |
| Bruno | Documented requests for every Phase 1 endpoint using local variables, no committed credentials |

Test negative paths: duplicate email, malformed JWT, expired tokens, reused refresh/reset tokens, invalid MFA, privilege escalation, cross-user session access, CSRF, disallowed CORS origin, oversized avatar and contact spam. Use isolated test data and never run destructive tests against the development database. Include accessibility and reduced-motion checks.

## 12. Run instructions and documentation

Backend (Windows PowerShell, after loading local environment variables):

```powershell
cd backend
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=dev
```

Frontend (separate terminal):

```powershell
cd frontend
npm ci
npm run dev
```

Expected local endpoints: frontend `http://localhost:5173`, backend `http://localhost:8080`, development Swagger UI `/swagger-ui/index.html`. Document any differences. Add scripts for lint, type checking, unit tests, build and end-to-end tests. Document SQL Server installation, database creation, migration permissions, environment setup, SMTP capture, admin bootstrap and troubleshooting in README. Provide `.env.example`, `.gitignore`, API documentation and a Phase 1 implementation report. Never commit actual `.env`, private keys, uploaded avatars or build artifacts.

## 13. Definition of done

- [ ] Java 21 backend builds and runs using Maven Wrapper.
- [ ] React frontend builds without TypeScript errors.
- [ ] SQL Server Express connects and Flyway migrations are reproducible.
- [ ] Public status, health and development API documentation work.
- [ ] Complete responsive landing page and functional contact form.
- [ ] Colourful reusable design system with light/dark/system themes.
- [ ] All authentication and account-management flows in Section 10 work.
- [ ] Platform RBAC and account ownership are enforced server-side; workspace RBAC is explicitly deferred.
- [ ] Security tests cover token misuse, account lockout and unauthorized access.
- [ ] Backend and frontend tests pass; actual commands and results recorded.
- [ ] No hardcoded credentials, misleading demo data or nonfunctional buttons.
- [ ] README enables a new developer to run the project locally.

## 14. Implementation handover

At completion, report implemented features, changed files, migration versions, API endpoints, test commands/results, startup steps, screenshots if available, known limitations and remaining tasks. Mark each milestone complete only when its acceptance criteria are verified. Stop at Phase 1; do not start Phase 2 automatically.

## 15. Design decisions and limitations

This specification follows the supplied FlowForge roadmap, technology stack, landing-page requirements, authentication module and colour palette. Proposed implementation details added for coding clarity include repository paths, API routes, schema columns, token lifetimes, SMTP capture, migration sequence and security controls. These are recommendations, not previously established implementation facts. Full workspace management and the dashboard belong to Phase 2. Free local development does not guarantee free production hosting or email delivery. This is an implementation specification, not generated or tested application source code.
