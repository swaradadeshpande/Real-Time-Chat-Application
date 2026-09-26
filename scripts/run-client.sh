#!/usr/bin/env bash
# Launches a terminal chat client.
# Usage: ./scripts/run-client.sh [host] [port]
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -f target/chat-app.jar ]; then
  echo "Building..."
  mvn -q package
fi

java -cp target/chat-app.jar com.chatapp.client.ChatClient "$@"
