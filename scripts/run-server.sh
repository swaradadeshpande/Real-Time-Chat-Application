#!/usr/bin/env bash
# Builds (if needed) and runs the chat server against a local MySQL instance.
# Override any of these by exporting them before running this script, e.g.:
#   CHAT_DB_PASSWORD=secret ./scripts/run-server.sh
set -euo pipefail
cd "$(dirname "$0")/.."

export CHAT_SERVER_PORT="${CHAT_SERVER_PORT:-5050}"
export CHAT_DB_URL="${CHAT_DB_URL:-jdbc:mysql://localhost:3306/chatapp}"
export CHAT_DB_USER="${CHAT_DB_USER:-root}"
export CHAT_DB_PASSWORD="${CHAT_DB_PASSWORD:-}"

if [ ! -f target/chat-app.jar ]; then
  echo "Building..."
  mvn -q package
fi

echo "Starting chat server on port $CHAT_SERVER_PORT ..."
java -jar target/chat-app.jar
