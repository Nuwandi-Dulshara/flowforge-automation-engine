#!/usr/bin/env bash
set -euo pipefail

: "${GITHUB_ENV:?Run within the GitHub Actions test job}"

password="Test9!$(openssl rand -hex 24)"
echo "::add-mask::$password"
export MSSQL_SA_PASSWORD="$password"

docker run -d --name flowforge-ci-sql \
  --env ACCEPT_EULA=Y --env MSSQL_PID=Developer --env MSSQL_SA_PASSWORD \
  -p 127.0.0.1:1433:1433 mcr.microsoft.com/mssql/server:2022-latest
docker run -d --name flowforge-ci-mail \
  -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 axllent/mailpit:v1.35.1

sql() {
  SQLCMDPASSWORD="$password" docker exec --env SQLCMDPASSWORD flowforge-ci-sql \
    /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -C -l 3 -b "$@"
}

for attempt in {1..45}; do
  if sql -Q 'SELECT 1' >/dev/null 2>&1; then
    sql -Q 'CREATE DATABASE [FlowForge_Test]'
    sql -Q 'CREATE DATABASE [FlowForge_Phase6_Fresh]'
    echo "TEST_DB_PASSWORD=$password" >> "$GITHUB_ENV"
    curl --fail --silent --show-error --retry 15 --retry-connrefused --retry-delay 1 \
      http://127.0.0.1:8025/api/v1/messages >/dev/null
    exit 0
  fi
  sleep 2
done

echo 'SQL Server did not accept connections within the startup window.' >&2
exit 1
