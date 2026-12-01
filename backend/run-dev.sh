#!/bin/sh
# Starts the backend with the development profile (messages go to the local outbox).
cd "$(dirname "$0")" || exit 1
if ! "${JAVA_HOME:-/missing}/bin/java" -version >/dev/null 2>&1; then
  STUDIO_JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  [ -x "$STUDIO_JBR/bin/java" ] && export JAVA_HOME="$STUDIO_JBR"
fi
exec mvn -B -q spring-boot:run -Dspring-boot.run.profiles=dev
