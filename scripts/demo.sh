#!/usr/bin/env sh
# One-command SearchForge demo. Uses Docker when available, otherwise runs backend + frontend locally.
#   ./scripts/demo.sh          # search, semantic search, reranking, extractive answers
#   ./scripts/demo.sh --ai     # also free local AI answers via Ollama (downloads an open model once)
set -e
cd "$(dirname "$0")/.."

if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
  if [ "$1" = "--ai" ]; then
    docker compose -f docker-compose.demo.yml --profile ai up --build
  else
    docker compose -f docker-compose.demo.yml up --build
  fi
  exit 0
fi

echo "Docker not found: starting the backend (Java 21) and the frontend (Node 20) directly."
echo "Open http://localhost:5173 once both are up. Press Ctrl+C to stop."
(cd backend && ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=dev) &
BACKEND_PID=$!
trap 'kill $BACKEND_PID 2>/dev/null' EXIT INT TERM
cd frontend
[ -d node_modules ] || npm ci
npm run dev
