#!/usr/bin/env bash
# Compare the checked-out tracker to an immutable Git revision in the same JVM.
set -euo pipefail
repo=$(git rev-parse --show-toplevel)
base=${1:-be8513bf7717eb70804f39b470580eb3e66f13f7}
tracker=app/src/main/java/com/airgesture/control/FingertipPatchTracker.kt
candidate=${2:-$repo/$tracker}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git -C "$repo" show "$base:$tracker" | sed 's/class FingertipPatchTracker/class BaselinePatchTracker/' > "$tmp/BaselinePatchTracker.kt"
sources=("$tmp/BaselinePatchTracker.kt" "$candidate" "$repo/tools/benchmarks/FingertipReplay.kt")
if command -v kotlinc >/dev/null; then
    kotlinc "${sources[@]}" -include-runtime -d "$tmp/replay.jar"
    classpath="$tmp/replay.jar"
else
    # The project Gradle distribution already includes Kotlin's CLI and stdlib.
    version=$(sed -n 's/.*gradle-\([0-9.]*\)-bin.zip.*/\1/p' "$repo/gradle/wrapper/gradle-wrapper.properties")
    libs=( "${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/gradle-$version-bin/"*/"gradle-$version/lib" )
    compiler_lib=${libs[0]}
    stdlib=( "$compiler_lib"/kotlin-stdlib-*.jar )
    java -cp "$compiler_lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
        -classpath "${stdlib[0]}" "${sources[@]}" -d "$tmp/replay.jar"
    classpath="$tmp/replay.jar:${stdlib[0]}"
fi
echo "baseline=$base; candidate blob=$(git hash-object "$candidate"); JVM=$(java -version 2>&1 | grep -m1 'version "')" >&2
java -Xms256m -Xmx512m -cp "$classpath" com.airgesture.control.FingertipReplayKt
