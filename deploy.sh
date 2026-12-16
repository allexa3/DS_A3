#!/usr/bin/env bash
# Builds the images and deploys the stack on Docker Swarm.  Usage: ./deploy.sh [stack-name]
set -euo pipefail
cd "$(dirname "$0")"
STACK="${1:-ems}"

[ -f .env ] || { echo "No .env found: run  cp .env.example .env  and edit it first."; exit 1; }
set -a; . ./.env; set +a          # docker stack deploy reads variables from the environment, not from .env

if [ "$(docker info --format '{{.Swarm.LocalNodeState}}')" != "active" ]; then
  echo "== initialising Docker Swarm"
  docker swarm init >/dev/null
fi

echo "== building images"
docker compose -f docker-stack.yml build

echo "== deploying stack '$STACK'"
docker stack deploy --detach=true -c docker-stack.yml "$STACK"

echo
echo "Started. Follow the start-up with:  docker stack services $STACK"
echo "Web application: http://localhost:${GATEWAY_PORT:-80}/"
