#!/usr/bin/env sh
set -eu

root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
java_bin=${JAVA_HOME:+$JAVA_HOME/bin/}
output="$root/target/jdbc-lab"
driver=${JDBC_DRIVER_JAR:-"$HOME/.m2/repository/org/postgresql/postgresql/42.7.11/postgresql-42.7.11.jar"}

if [ ! -f "$driver" ]; then
    echo "Сначала выполните ./mvnw package -DskipTests или укажите JDBC_DRIVER_JAR." >&2
    exit 1
fi

mkdir -p "$output"
"${java_bin}javac" -d "$output" "$root"/src/test/java/com/ticketflow/lab/JdbcReservationLab.java \
    "$root"/src/test/java/com/ticketflow/lab/LabMain.java
exec "${java_bin}java" -cp "$output:$driver" com.ticketflow.lab.LabMain "$@"
