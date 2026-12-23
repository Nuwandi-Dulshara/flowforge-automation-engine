# FlowForge

[![Quality checks](https://github.com/Nuwandi-Dulshara/flowforge-automation-engine/actions/workflows/quality.yml/badge.svg)](https://github.com/Nuwandi-Dulshara/flowforge-automation-engine/actions/workflows/quality.yml)

FlowForge is a workspace-based workflow automation platform. Build automations visually, publish versioned workflows, and run them manually, on a schedule, or from a webhook. Spring Boot hosts the API and background workers, React provides the builder and operations console, and SQL Server stores workspaces, definitions, execution history and audit records.

![FlowForge visual workflow editor](docs/screenshots/workflow-builder.png)

## Architecture and repository layout

```text
React UI -> Spring Boot API and workers -> SQL Server
                     |-- HTTP and SMTP integrations
                     +-- Optional isolated Lua worker
```

| Directory | Contents |
| --- | --- |
| `backend/` | Java 21 and Spring Boot modules, Flyway migrations, Maven Wrapper, and backend tests |
| `frontend/` | React and TypeScript UI, Vite, React Flow, Vitest, and Playwright |
| `docs/` | Bruno API requests and application screenshots |
| `scripts/` | Database setup, environment loading, and verification scripts |
| `.github/` | Quality checks and release candidate packaging |

## Workspaces and workflows

Sign in with a verified account, then create a workspace. Use the workspace switcher to move between memberships. Workspace administrators can invite members by email, manage roles and settings, and archive and restore workspaces. The current owner can transfer ownership from Team members.

Create folders and tags from Workflow folders. Workflows start as inactive drafts. Use the workflow detail page to edit metadata or manage private collaborators. The dashboard reads live inventory and activity from SQL Server. Publish a saved workflow revision, run it from Workflow runs, or configure a schedule from the workspace integrations area.

Flyway applies versioned SQL Server migrations at startup. The schema and its upgrade history are in [Flyway migrations](backend/src/main/resources/db/migration).

## Visual workflow builder

Open an existing workflow and choose **Open visual editor**. Add a trigger from the node library, connect its output to another node, then select a node to configure it. The editor validates and saves drafts, and supports JSON import and export. Lua source is edited locally in Monaco. Use the workflow detail and workspace integration screens for publishing, execution and scheduling.

## Manual workflow execution

Save a valid graph with a Manual Trigger, then use **Workflow runs** on the workflow detail page to enter a JSON object and queue the saved revision. The page shows history, node outcomes and execution controls. The workspace **Executions** page includes history filters, trends, and dead letters. The worker stores the saved revision with the run and uses persisted leases and checkpoints for recovery.

### Isolated Lua

Package the backend, then build the locally trusted worker image with Docker switched to Linux containers.

```powershell
cd backend
.\mvnw.cmd -DskipTests package
docker build --network none -f lua-worker.Dockerfile -t flowforge-lua-worker:local .
```

Set `FLOWFORGE_EXECUTION_LUA_IMAGE=flowforge-lua-worker:local` for the backend and restart it. The workflow editor can then validate and test Lua, and saved Lua nodes can run in workflows. Leave the setting blank to disable Lua execution. The worker runs the configured image in disposable containers with networking disabled and resource limits.

## Prerequisites

- Java 21. The backend includes the Maven Wrapper.
- Node.js 22 LTS and npm.
- SQL Server 2022 (Express is sufficient for local development) and Mailpit for local email testing.
- Docker with Linux containers for the optional Lua worker and container deployment.

## Configure SQL Server Express

1. Install the Database Engine and SSMS. Enable TCP/IP for your Express instance in SQL Server Configuration Manager. Set a fixed TCP port under IPAll and restart the service. Use the same port in your JDBC URL.
2. For SQL authentication, enable mixed mode in SSMS, restart the instance, and create the dedicated SQL logins `flowforge_app` and `flowforge_migration` with unique strong passwords. Windows authenticated principals are also supported by the JDBC driver.
3. Connect as a database administrator and run [Initialize-FlowForgeDatabase.sql](scripts/Initialize-FlowForgeDatabase.sql). It creates `FlowForge`, maps the logins and grants runtime DML and migration DDL permissions. Run it after the initial migration as well to deny the runtime principal access to Flyway’s ledger.
4. For integration tests, create a separate empty database named `FlowForge_Test`. Give a separate test principal permission to apply migrations and manipulate test data in that database only. Configure `TEST_DB_URL`, `TEST_DB_USERNAME` and `TEST_DB_PASSWORD`.

The development example accepts a local self-signed SQL Server certificate. Configure a trusted certificate and certificate validation for production.

## Start the application

Run Mailpit with SMTP on localhost port 1025 and its UI on port 8025. Capture mail stays local. If Windows reserves port 1025, start Mailpit with `--smtp 127.0.0.1:10250` and set `MAIL_PORT=10250`.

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

## Tests

Run `.\mvnw.cmd clean verify` from `backend/` to compile, test and package the API.

```powershell
cd frontend
npm run lint
npm run typecheck
npm run test:coverage
npm run build
npx playwright install chromium
npm run test:e2e
```

Use the backend with the `test` profile and the isolated test database for Playwright. In the test-server terminal use the test database as the only datasource and clear any development `SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD` overrides. Stop that server before running the Spring acceptance tests so its mail worker cannot consume the test outbox. Start Mailpit and Vite first. Playwright uses `E2E_WEB_URL` and `E2E_MAILPIT_URL` if set. Stop any development server using port 8080 before replacing it with the test server. SQL Server integration tests are selected by the isolated `TEST_DB_URL`.

## Troubleshooting

- For JDBC errors, verify the service is running, TCP/IP is enabled, the URL uses the configured port and credentials map to a user in the target database.
- For Flyway permission errors, verify the migration principal and environment variables. Add subsequent migrations instead of editing an applied version.
- For missing email, verify that Mailpit listens on port 1025. The encrypted outbox retries failed delivery until its expiry and records delivery failures in structured logs.
- For browser authentication errors, use the same hostname consistently and serve the frontend through the Vite proxy or a same-origin deployment.
- Production uses the `prod` profile, an HTTPS reverse proxy, a validated SQL Server certificate, secure cookies and authenticated SMTP. Use the proxy to enforce HTTPS and trust only proxy-supplied forwarding headers.

Secrets, generated output and local application data are ignored. Keep the encryption key stable across restarts to preserve access to enrolled MFA secrets and queued mail.

## Integrations

Workspace resources include API connections, encrypted credentials, webhooks, schedules, and notifications. In the builder, use the HTTP Request, Send Webhook, Send Email, and data transformation nodes to connect services and process data. Publish and activate an externally triggered workflow before enabling its webhook or schedule. Open **Executions** to inspect its history and outcomes.

The backend uses Apache HttpClient for outbound HTTP, Spring Mail for SMTP, and Spring scheduling with persisted SQL Server occurrences. Set `APP_INTEGRATION_ENCRYPTION_KEY` to a separate Base64-encoded 32-byte key if you want dedicated encryption for new and rotated integration credentials.

## Administration and operations

The workspace includes workflow templates, version history and audit search and export. Platform administrators can use System Health to inspect live and historical measurements, configure alert rules and execution admission, and request database backups when enabled by deployment configuration. Deployments can opt in to daily backups and local file retention.

## API reference and screenshots

In the development profile, open **Swagger UI** at `http://localhost:8080/swagger-ui/index.html` or fetch OpenAPI JSON at `http://localhost:8080/v3/api-docs`. The [Bruno collection](docs/bruno) includes runnable requests for core account, session, and status endpoints.

[Landing page](docs/screenshots/landing-light.png) | [Desktop dashboard](docs/screenshots/dashboard-desktop-light.png) | [Mobile dashboard](docs/screenshots/dashboard-mobile-dark.png) | [Sign-in](docs/screenshots/sign-in.png)

## Deployment and recovery

Use the production Compose configuration with a separately managed SQL Server and SMTP relay. Populate `.env.production` from `.env.example` using deployment-specific secrets. Set `APP_PUBLIC_URL` and `APP_ALLOWED_ORIGINS` to the public HTTPS origin, use validated SQL Server TLS, and configure authenticated SMTP with STARTTLS.

```sh
docker compose --env-file .env.production config --quiet
docker compose --env-file .env.production build
docker compose --env-file .env.production up -d
```

Compose publishes the web proxy on host loopback. Terminate TLS at a trusted edge, keep the API and SQL Server private, and preserve same-origin API and SPA routing. Configure SQL Server and SMTP with addresses reachable from the API container. For a native deployment, run the packaged JAR with the `prod` profile and serve the built frontend through an HTTPS proxy. [Nginx routing configuration](frontend/nginx.conf)

Check `/actuator/health` from the private backend network and `/api/v1/public/status` through the web proxy. Before deployment, record the artifact checksums and migration version, verify a database backup, and retain the previous frontend, backend, configuration, encryption keys, and avatar files. Confirm the previous backend supports the current schema before rolling back both packages together. If recovery requires restoring a database, verify it separately before cutover.

The [release candidate workflow](.github/workflows/release-candidate.yml) packages the backend and frontend and records checksums for the selected commit. Review [changes](CHANGELOG.md) and test evidence before publishing a stable release.

## Project policies

[Contributing](CONTRIBUTING.md) | [Code of conduct](CODE_OF_CONDUCT.md) | [Security reporting](SECURITY.md) | [MIT license](LICENSE)
