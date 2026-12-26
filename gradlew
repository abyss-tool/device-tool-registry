#!/bin/sh
# Gradle wrapper launcher. Binary gradle-wrapper.jar is intentionally not committed;
# run `gradle wrapper --gradle-version 8.11.1` once, or copy it from a Gradle distribution.
set -e

APP_HOME=$(cd "$(dirname "$0")" >/dev/null 2>&1 && pwd -P)
CLASSPATH="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

if [ ! -f "$CLASSPATH" ]; then
    echo "ERROR: gradle/wrapper/gradle-wrapper.jar is missing." >&2
    echo "Run: gradle wrapper --gradle-version 8.11.1  (or copy the jar from a Gradle distribution)" >&2
    echo "You can still verify everything without Gradle: sh scripts/verify-android.sh" >&2
    exit 1
fi

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVACMD="$JAVA_HOME/bin/java"
else
    JAVACMD=$(command -v java)
fi

# 注意：这里不能写成 '"-Xmx64m" "-Xms64m"'，否则引号会作为字面参数传给 java。
DEFAULT_JVM_OPTS="-Xmx64m -Xms64m"

# shellcheck disable=SC2086
exec "$JAVACMD" $DEFAULT_JVM_OPTS $JAVA_OPTS $GRADLE_OPTS \
    -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
