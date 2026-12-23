#!/usr/bin/env bash
set -euo pipefail

export JWT_SIGNING_KEY="$(openssl rand -base64 32)"
export APP_ENCRYPTION_KEY="$(openssl rand -base64 32)"
echo "::add-mask::$JWT_SIGNING_KEY"
echo "::add-mask::$APP_ENCRYPTION_KEY"
export APP_PUBLIC_URL=http://localhost:5173
export MAIL_HOST=127.0.0.1
export MAIL_PORT=1025
export AVATAR_DIRECTORY="$RUNNER_TEMP/flowforge-avatars"

packages=(ci-package/flowforge-*.jar)
java -jar "${packages[0]}" --spring.profiles.active=test --server.address=127.0.0.1 \
  >"$RUNNER_TEMP/flowforge-api.log" 2>&1 &
api_pid=$!
(cd frontend && exec node node_modules/vite/bin/vite.js preview --host localhost --port 5173 --strictPort) \
  >"$RUNNER_TEMP/flowforge-web.log" 2>&1 &
web_pid=$!
trap 'kill "$api_pid" "$web_pid" 2>/dev/null || true' EXIT

for attempt in {1..45}; do
  if curl -fsS http://127.0.0.1:8080/actuator/health >/dev/null 2>&1 &&
    curl -fsS http://localhost:5173 >/dev/null 2>&1; then
    cd frontend
    npm run test:e2e
    exit
  fi
  if ! kill -0 "$api_pid" "$web_pid" 2>/dev/null; then
    break
  fi
  sleep 2
done

echo 'The isolated application did not become ready.' >&2
exit 1
