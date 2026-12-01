# Shared by setup.sh and backend/run-dev.sh. Source this file, then call find_java.
# Sets JAVA_HOME (when needed) to a JDK 21 or newer that actually runs.

java_major() {
  "$1" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -n 1
}

usable_jdk() {
  [ -n "$1" ] && [ -x "$1/bin/java" ] && [ -x "$1/bin/javac" ] || return 1
  major=$(java_major "$1/bin/java")
  [ -n "$major" ] && [ "$major" -ge 21 ]
}

find_java() {
  mac_home=""
  [ -x /usr/libexec/java_home ] && mac_home=$(/usr/libexec/java_home -v 21+ 2>/dev/null)
  for candidate in "${JAVA_HOME:-}" "$mac_home" "/Applications/Android Studio.app/Contents/jbr/Contents/Home"; do
    if usable_jdk "$candidate"; then
      export JAVA_HOME="$candidate"
      return 0
    fi
  done
  # Fall back to whatever "java" is on the PATH.
  if command -v java >/dev/null 2>&1; then
    major=$(java_major java)
    if [ -n "$major" ] && [ "$major" -ge 21 ]; then
      unset JAVA_HOME
      return 0
    fi
  fi
  return 1
}
