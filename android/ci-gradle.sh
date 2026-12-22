#!/usr/bin/env bash
# 2026-12-23 (owner: "the build you pushed failed").
#
# The failure was NOT our code. Gradle could not fetch the Hilt plugin marker from Google's Maven:
#   Plugin [id: 'com.google.dagger.hilt.android', version: '2.52'] was not found ...
#   could not resolve plugin artifact 'com.google.dagger.hilt.android:com.google.dagger.hilt.android.gradle.plugin:2.52'
# It is the same registry flake that hit run 50695832964 on 2026-12-21, where the very next run on
# the same code was green. A cold CI cache makes it more likely: there is no local marker to fall
# back on, so one bad response from dl.google.com fails the whole job.
#
# This wrapper retries ONLY that class of failure - dependency and plugin resolution, HTTP errors
# from the repositories - and never a compile or test failure, so a real break still fails on the
# first attempt and the log stays honest about what it was.
set -uo pipefail

attempts=${CI_GRADLE_ATTEMPTS:-3}
transient='could not resolve plugin artifact|UnknownPluginException|Could not GET|Could not HEAD|Could not resolve all (files|artifacts|dependencies)|Connection reset|Read timed out|502 Bad Gateway|503 Service Unavailable|Remote host terminated'

for i in $(seq 1 "$attempts"); do
  log="/tmp/gradle-attempt-$i.log"
  set +e
  ./gradlew "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  set -e
  if [ "$code" -eq 0 ]; then
    exit 0
  fi
  if grep -qE "$transient" "$log"; then
    echo "::warning::attempt $i of $attempts failed while resolving a dependency or plugin (registry flake), retrying"
    sleep $((i * 20))
    continue
  fi
  echo "::error::attempt $i failed for a reason a retry cannot fix; see the log above."
  exit "$code"
done

echo "::error::all $attempts attempts failed while resolving dependencies; the registry is not answering."
exit 1
