#!/bin/sh
# Starts the backend with the development profile (messages go to the local outbox).
cd "$(dirname "$0")" || exit 1
. ../scripts/find-java.sh
find_java || echo "Warning: no working JDK 21 or newer was found. Run ./setup.sh for help." >&2
exec mvn -B -q spring-boot:run -Dspring-boot.run.profiles=dev
