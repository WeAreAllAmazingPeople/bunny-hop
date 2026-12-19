#!/usr/bin/env bash
# Chaos tests call rabbitmqctl (env RABBITMQCTL). In CI the broker is a service container,
# so forward the call into it. RABBITMQ_CONTAINER is the service container id.
set -euo pipefail
: "${RABBITMQ_CONTAINER:?RABBITMQ_CONTAINER must be set}"
exec docker exec "$RABBITMQ_CONTAINER" rabbitmqctl "$@"
