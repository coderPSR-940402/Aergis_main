#!/usr/bin/env bash
# Compare real implementations on the same direct planes in one warmed JVM.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
base=$(git rev-parse "${1:-origin/baseline-successful-apk}")
file=app/src/main/java/com/airgesture/control/Yuv420Pixels.kt
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git show "$base:$file" | sed 's/Yuv420Pixels/ReferencePixels/g' > "$tmp/ReferencePixels.kt"
sources=("$tmp/ReferencePixels.kt" "$file" tools/benchmarks/YuvReplay.kt)
echo "base=$base candidate=$(git hash-object "$file")"
if command -v kotlinc >/dev/null; then
    kotlinc "${sources[@]}" -include-runtime -d "$tmp/replay.jar"
    cp="$tmp/replay.jar"
else
    version=$(sed -n 's/.*gradle-\([0-9.]*\)-bin.zip.*/\1/p' gradle/wrapper/gradle-wrapper.properties)
    libs=( "${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/gradle-$version-bin/"*/"gradle-$version/lib" )
    stdlib=( "${libs[0]}"/kotlin-stdlib-*.jar )
    java -cp "${libs[0]}/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
        -classpath "${stdlib[0]}" "${sources[@]}" -d "$tmp/replay.jar"
    cp="$tmp/replay.jar:${stdlib[0]}"
fi
java -Xms256m -Xmx512m -cp "$cp" com.airgesture.control.YuvReplayKt
