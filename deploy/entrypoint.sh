#!/bin/sh
# Everything Forja keeps lives in /data: agents, flows, tools, test cases and the database.
set -e
mkdir -p /data
for d in agents flows tools crivo; do
  if [ ! -d "/data/$d" ]; then cp -r "/app/seed/$d" "/data/$d"; fi
done
cd /data
exec java ${JAVA_OPTS:--XX:MaxRAMPercentage=60} -jar /app/app.jar "$@"
