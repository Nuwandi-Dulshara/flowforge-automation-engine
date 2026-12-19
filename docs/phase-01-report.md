# FlowForge Phase 1 implementation report

Phase 1 implements the project foundation as a Spring Boot modular monolith and React frontend. The scope ends with account management and the protected welcome page. Workflow editing, execution and workspace management belong to Phase 2.

## Milestones

| Milestone | Implementation and verification |
| --- | --- |
| 1. Backend setup | Java 21, Maven Wrapper, REST, structured logs, correlation IDs, validation, explicit CORS, Actuator health and development OpenAPI. Verified Java compilation and live status, health and Swagger endpoints. |
| 2. Frontend setup | Strict TypeScript, React Router, TanStack Query, Zustand, React Hook Form and Zod. Routes, error screens, session restoration and Vite API proxy verified through unit and browser tests. |
| 3. SQL Server and Flyway | SQL Server 2022 Express with isolated test data. Flyway migrations V1–V7 cover the foundation schema, security mail outbox and MFA challenges. Applied all seven migrations to the empty development schema. Verified migration validation on a subsequent test-database start, normalized-email uniqueness and account constraints with SQL Server Express. |
| 4. Design system and landing | Responsive navigation, illustrated workflow preview, planned features, integrations and templates, process and use-case sections, FAQ and contact. Reusable components and persisted light, dark and system theme. Verified keyboard FAQ and menu interaction, reduced motion and layout widths of 320, 768 and 1440 pixels. |
| 5. Authentication and RBAC | Registration, SMTP verification and reset, BCrypt, signed JWT access tokens, cookie rotation and reuse revocation, remember-me, MFA with recovery codes, profile and avatar management, session controls, audit history and platform user administration. Verified server-side authorization, lockout, expiry and ownership protections. |

## Code and schema

- `backend/` contains authentication, account and admin services, audit and notification jobs, the contact service and the Spring security configuration.
- `frontend/` contains the route shell, public site, authentication screens, account pages and production dependency lockfile.
- `scripts/` contains PowerShell environment loading and dedicated SQL Server principal setup.
- `docs/bruno/` contains request definitions for the Phase 1 API and operational status endpoints. The [API guide](api.md) lists methods, security and request setup.

| Migration | Changes |
| --- | --- |
| V1 | Users, roles, permissions and platform-only assignments |
| V2 | Refresh, verification and reset tokens and login history |
| V3 | MFA credentials, recovery codes and user settings |
| V4 | Security activity and contact messages |
| V5 | Platform and workspace role definitions and permission mappings |
| V6 | Encrypted, retryable security email outbox |
| V7 | Expiring, single-use MFA login challenges |

## Test results

| Command or check | Result |
| --- | --- |
| Backend `mvnw.cmd verify` with `FlowForge_Test` | 14 passed, no skipped tests |
| Frontend `npm ci`, `npm run build`, `npm run lint`, `npm run typecheck` | Passed |
| Frontend `npm test` | 15 passed |
| Frontend `npm run test:e2e` with Chromium, real API and Mailpit | 5 passed on the patched build |
| Frontend `npm audit` | Zero reported advisories on the pinned lockfile |
| Live HTTP | Minimal health `UP`, public status `UP`, development Swagger HTTP 200 |

The backend suite covers SQL uniqueness, CSRF, disallowed CORS, oversized JSON and avatar input, contact spam, email proof expiry and reuse, password reset reuse, refresh reuse, JWT validation, cross-account session access, temporary lockout, disabled users, permission checks and last-administrator protection.

The test run surfaced a browser sign-out redirect race, a JDBC UTC timestamp mismatch and a SQL Server last-admin lock failure. The final implementation coordinates navigation and session state, uses direct JDBC Java time mapping and serializes administrator changes on the seeded role row. [Hibernate JDBC mapping reference](https://docs.hibernate.org/orm/6.6/javadocs/org/hibernate/cfg/MappingSettings.html)

The packaged bootstrap command assigned Super Admin to a verified test account. The temporary role was removed after the check.

The browser suite also verified profile editing and avatar upload and removal, session restoration, the Super Admin route guard, MFA enrollment, recovery-code replacement and MFA disable. Rollup reported an annotation warning in Zod dependency comments and completed the production build.

## Local setup and handover

Follow the [README](../README.md) to configure secrets and SQL principals, start Mailpit, load backend settings and run Maven and Vite. The local Express instance was `FLOWFORGE` on TCP **1568**. The test connection used Windows integrated authentication. Separately provisioned SQL migration and runtime logins remain a local setup step. Automatic approval rejected changing the instance to mixed SQL authentication and fixing its TCP port because those persistent security settings could broaden network exposure. The isolated verification used Windows authentication as installed.

The default frontend and backend ports are 5173 and 8080. The browser verification used Mailpit’s normal HTTP port 8025 and SMTP port **10250**, because Windows blocked SMTP port 1025. HTTPS and production SMTP require deployment configuration and were outside the local test environment.

Screenshots are available for [desktop light](screenshots/landing-light.png), [desktop dark](screenshots/landing-dark.png) and [mobile](screenshots/landing-mobile.png).
