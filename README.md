# FlowForge

FlowForge is a modular Spring Boot and React application for low-code business automation. Phase 1 provides the public site and account foundation. Phase 2 adds the authenticated workspace dashboard, team management, workflow inventory and organisation. See the [implementation report](docs/phase-01-report.md), [API guide](docs/api.md) and [Phase 1 specification](PHASE_01_PROJECT_FOUNDATION.md).

## Repository languages

| Language | Used for |
| --- | --- |
| Java | Spring Boot services, security integration and backend tests |
| TypeScript | React screens, API clients, Vite and browser tests |
| CSS | Themes, responsive layout and dashboard styling |
| T-SQL | SQL Server schema, constraints, indexes and migration scripts |
| JavaScript | Frontend tooling and lint configuration |
| HTML | Vite application entry point |
| PowerShell | Windows environment and local development scripts |

GitHub calculates the repository language breakdown from files on the default branch. [View the GitHub language breakdown](https://github.com/Nuwandi-Dulshara/flowforge-automation-engine).

## Workspaces and workflows

Sign in with a verified account, then create a workspace. Use the workspace switcher to move between memberships. Workspace administrators can invite members through Mailpit, manage roles and settings, and archive and restore workspaces. The current owner can transfer ownership from Team members.

Create folders and tags from Workflow folders. Workflows start as inactive drafts. Use the workflow detail page to edit metadata or manage private collaborators. The dashboard reads live inventory and activity from SQL Server. Publishing, execution and scheduling become available in later phases.

Flyway applies additive migrations V8–V11 at backend startup. Existing Phase 1 records and migration files are preserved. See the [Phase 2 implementation report](PHASE_02_IMPLEMENTATION_REPORT.md) for verification and [API guide](docs/api.md) for workspace endpoints.

## Tools

- Eclipse Temurin Java 21 and the included Maven Wrapper 3.3.4 with Maven 3.9.14.
- Node.js 22 LTS with npm. The verified local versions were Node 22.16.0 and npm 11.4.2.
- SQL Server 2022 Express, SSMS and Mailpit, a local SMTP inbox.
- VS Code with Extension Pack for Java, Spring Boot Extension Pack, ESLint, Prettier and Tailwind CSS IntelliSense.

Spring Boot 3.5.16 manages Spring Security 6.5.11, Microsoft JDBC 12.10.2, Hibernate 6.6.53.Final, Flyway 11.7.2 and JUnit. Springdoc is pinned to 2.8.17 and java-otp to 0.4.0. The frontend pins React 19.2.3, TypeScript 5.9.3, Vite 7.3.8, Tailwind 4.1.18, React Router 7.18.8, Motion 12.23.26, Vitest 4.1.12 and Playwright 1.57.0. See the npm lockfile for the resolved tree.

## Configure SQL Server Express

1. Install the Database Engine and SSMS. Enable TCP/IP for your Express instance in SQL Server Configuration Manager. Set a fixed TCP port under IPAll and restart the service. The verified `FLOWFORGE` instance listened on port **1568**.
2. For SQL authentication, enable mixed mode in SSMS, restart the instance, and create the dedicated SQL logins `flowforge_app` and `flowforge_migration` with unique strong passwords. Windows authenticated principals are also supported by the JDBC driver.
3. Connect as a database administrator and run [Initialize-FlowForgeDatabase.sql](scripts/Initialize-FlowForgeDatabase.sql). It creates `FlowForge`, maps the logins and grants runtime DML and migration DDL permissions. Run it after the initial migration as well to deny the runtime principal access to Flyway’s ledger.
4. For integration tests, create a separate empty database named `FlowForge_Test`. Give a separate test principal permission to apply migrations and manipulate test data in that database only. Configure `TEST_DB_URL`, `TEST_DB_USERNAME` and `TEST_DB_PASSWORD`.

The development example accepts a local self-signed SQL Server certificate. Configure a trusted certificate and certificate validation for production.

## Start the application

Run Mailpit with SMTP on localhost port 1025 and its UI on port 8025. Capture mail stays local. If Windows reserves port 1025, start Mailpit with `--smtp 127.0.0.1:10250` and set `MAIL_PORT=10250`. Browser verification used port 10250.

Copy `.env.example` to `.env` and fill the actual port, logins and passwords. Generate two separate random 32-byte keys and store their Base64 values as `JWT_SIGNING_KEY` and `APP_ENCRYPTION_KEY`. This PowerShell command generates one key. Run it twice in a private terminal.

```powershell
$flowForgeKey = New-Object byte[] 32
$flowForgeRandom = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$flowForgeRandom.GetBytes($flowForgeKey)
[Convert]::ToBase64String($flowForgeKey)
$flowForgeRandom.Dispose()
```

Load the backend environment and start Spring Boot from the repository root.

```powershell
. .\scripts\Import-FlowForgeEnv.ps1
cd backend
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
```

Start Vite in a second terminal.

```powershell
cd frontend
npm ci
npm run dev
```

| Address | Purpose |
| --- | --- |
| `http://localhost:5173` | FlowForge website |
| `http://localhost:8080/api/v1/public/status` | Application status |
| `http://localhost:8080/actuator/health` | Minimal health check |
| `http://localhost:8080/swagger-ui/index.html` | Development API documentation |
| `http://localhost:8025` | Mailpit inbox |

### Bootstrap the first Super Admin

Register using your own password and verify the account from the local inbox. In a terminal with the backend environment loaded, set `FLOWFORGE_BOOTSTRAP_EMAIL` to that verified account’s email, then run the packaged application once with `--spring.profiles.active=dev,bootstrap-admin`. The command exits when finished and refuses to create another administrator while an active Super Admin exists.

```powershell
cd backend
$env:FLOWFORGE_BOOTSTRAP_EMAIL = Read-Host 'Verified account email'
java -jar target/flowforge-0.1.0.jar --spring.profiles.active=dev,bootstrap-admin
Remove-Item Env:FLOWFORGE_BOOTSTRAP_EMAIL
```

### Tests

```powershell
cd frontend
npm run lint
npm run typecheck
npm test
npm run build
npx playwright install chromium
npm run test:e2e
```

Use the backend with profiles `dev,test` and the isolated test database for Playwright. In the test-server terminal use the test database as the only datasource and clear any development `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD` overrides. Stop that server before running the Spring acceptance tests so its mail worker cannot consume the test outbox. Start Mailpit and Vite first. Playwright uses `E2E_WEB_URL` and `E2E_MAILPIT_URL` if set. Stop any development server using port 8080 before replacing it with the test server. SQL Server integration tests are selected by the isolated `TEST_DB_URL`.

### Troubleshooting

- For JDBC errors, verify the service is running, TCP/IP is enabled, the URL uses the configured port and credentials map to a user in the target database.
- For Flyway permission errors, verify the migration principal and environment variables. Add subsequent migrations instead of editing an applied version.
- For missing email, verify that Mailpit listens on port 1025. The encrypted outbox retries failed delivery until its expiry and records delivery failures in structured logs.
- For browser authentication errors, use the same hostname consistently and serve the frontend through the Vite proxy or a same-origin deployment.
- Production uses the `prod` profile, an HTTPS reverse proxy, a validated SQL Server certificate, secure cookies and authenticated SMTP. Use the proxy to enforce HTTPS and trust only proxy-supplied forwarding headers.

Secrets, compiled output, local tools and uploaded avatars are ignored. Keep the encryption key stable across restarts to preserve access to enrolled MFA secrets and queued mail.
