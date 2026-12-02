#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 ]]; then
  printf 'Usage: %s /path/to/tla2tools.jar (TLA+ Tools v1.7.4)\n' "$0" >&2
  exit 2
fi
jar=$1
if [[ $jar != /* ]]; then jar=$PWD/$jar; fi
if [[ ! -r $jar ]]; then
  printf 'Cannot read %s\n' "$jar" >&2
  exit 2
fi
expected_sha=936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88
if command -v sha256sum >/dev/null; then
  checksum=$(sha256sum < "$jar")
else
  checksum=$(shasum -a 256 < "$jar")
fi
if [[ ${checksum%% *} != "$expected_sha" ]]; then
  printf 'Use the official TLA+ Tools v1.7.4 release jar. Expected SHA-256 %s.\n' "$expected_sha" >&2
  exit 2
fi

models=$(cd -- "$(dirname -- "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
cp "$models"/*.tla "$models"/*.cfg "$scratch/"
cd -- "$scratch"

java -cp "$jar" pcal.trans -nocfg ConsumerLifecycle.tla
sed 's/[[:blank:]]*$//' ConsumerLifecycle.tla > ConsumerLifecycle.clean
if ! diff -u "$models/ConsumerLifecycle.tla" ConsumerLifecycle.clean; then
  printf 'Regenerate ConsumerLifecycle.tla with the pinned PlusCal translator.\n' >&2
  exit 1
fi

expect_counterexample() {
  local module=$1 config=$2 expected=$3 status=0
  java -XX:+UseParallelGC -Xmx512m -cp "$jar" tlc2.TLC -workers 1 -seed 1 -fp 0 \
    -metadir "$scratch/$config.states" -config "$config.cfg" "$module.tla" > "$config.log" 2>&1 || status=$?
  if [[ $status == 12 ]] &&
    grep -Fxq "Error: Invariant $expected is violated." "$config.log"; then
    printf 'EXPECTED COUNTEREXAMPLE %s (%s)\n' "$config" "$expected"
  else
    cat "$config.log" >&2
    printf 'Unexpected TLC result (%d) for %s\n' "$status" "$config" >&2
    return 1
  fi
}

expect_counterexample ConsumerLifecycle ConsumerLifecycle-legacy-duplicate SingleGeneration
expect_counterexample ConsumerLifecycle ConsumerLifecycle-legacy-join JoinedImpliesNoLiveWorkers
expect_counterexample SqsDelivery SqsDelivery-legacy-no-report NoSilentFailures
expect_counterexample SqsDelivery SqsDelivery-duplicate-effects EffectsAtMostOnce
expect_counterexample SqsDelivery SqsDelivery-stale-success SuccessResponseMeansRemoved
