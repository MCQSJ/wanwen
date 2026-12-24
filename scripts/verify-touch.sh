#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
#
# verify-touch.sh —— 手势层最小 JVM harness，一条命令跑完 PointerTracker 单测
#
# 做什么：
#   1. 在临时目录里现搭一个纯 JVM 的 Kotlin 工程（不依赖 Android SDK、不依赖本机手工目录）；
#   2. 从本仓库复制 touch/PointerTracker.kt、touch/TouchTuning.kt、wanwen/WanwenSpec.kt 与
#      PointerTrackerTest.kt；
#   3. 跑 ./gradlew test，解析 JUnit XML，打印 tests / failures / errors 汇总；
#   4. XML 与 summary.txt 落到 --out（默认 <repo>/build/verify-touch，已被 .gitignore 覆盖），临时目录默认清理。
#
# 用法（在任意目录执行均可，脚本自己定位仓库根）：
#   scripts/verify-touch.sh                 # 默认临时目录 /tmp/wanwen-touch-verify
#   scripts/verify-touch.sh --keep          # 保留临时目录，便于看编译过程
#   scripts/verify-touch.sh --out DIR       # 指定 XML / summary 输出目录
#   scripts/verify-touch.sh --work DIR      # 指定临时工作目录
#
# 环境：
#   * 需要 JDK 21（未设 JAVA_HOME 时自动用 C:\DevKit\jdk21，存在才用）；
#   * Gradle 用仓库自带的 wrapper（apps/android/gradlew），首次运行需要能解析 mavenCentral；
#   * Windows 上在 Git Bash（MSYS）里执行。
#
# 退出码：0 = 全部通过 · 1 = 编译失败 / 有用例失败 · 2 = 环境或源文件缺失
#
# 幂等：每次运行都重建临时目录，可重复执行任意次。

set -euo pipefail

usage() { sed -n '4,30p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }

WORK="${TMPDIR:-/tmp}/wanwen-touch-verify"
OUT=""
KEEP=0
while [ $# -gt 0 ]; do
  case "$1" in
    --work) WORK="${2:?--work 需要目录}"; shift 2 ;;
    --out)  OUT="${2:?--out 需要目录}"; shift 2 ;;
    --keep) KEEP=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "未知参数: $1" >&2; usage >&2; exit 2 ;;
  esac
done

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd "$SCRIPT_DIR/.." && pwd)
SRC_MAIN="$REPO_ROOT/apps/android/app/src/main/java/com/osfans/trime/wanwen"
SRC_TEST="$REPO_ROOT/apps/android/app/src/test/java/com/osfans/trime/wanwen"
WRAPPER_DIR="$REPO_ROOT/apps/android"
[ -n "$OUT" ] || OUT="$REPO_ROOT/build/verify-touch"

need_file() { [ -f "$1" ] || { echo "缺文件: $1" >&2; exit 2; }; }
need_file "$SRC_MAIN/touch/PointerTracker.kt"
need_file "$SRC_MAIN/touch/TouchTuning.kt"
need_file "$SRC_MAIN/WanwenSpec.kt"
need_file "$SRC_TEST/touch/PointerTrackerTest.kt"
need_file "$WRAPPER_DIR/gradlew"
need_file "$WRAPPER_DIR/gradle/wrapper/gradle-wrapper.jar"

# JDK：Windows 上不显式指定就会捡到更新的 JDK（Kotlin 目标版本会对不上）。
# 本脚本走的是 bash 版 gradlew，所以 JAVA_HOME 用 POSIX 路径；已设成 Windows 路径时保持原样。
if [ -z "${JAVA_HOME:-}" ] && [ -x "/c/DevKit/jdk21/bin/java.exe" ]; then
  export JAVA_HOME='/c/DevKit/jdk21'
fi
if [ -n "${JAVA_HOME:-}" ]; then
  case "$JAVA_HOME" in
    *\\*) JAVA_BIN="$JAVA_HOME\\bin\\java.exe" ;;
    *)    JAVA_BIN="$JAVA_HOME/bin/java" ;;
  esac
fi
if ! command -v java >/dev/null 2>&1 && ! { [ -n "${JAVA_BIN:-}" ] && [ -x "$JAVA_BIN" ]; }; then
  echo "找不到 java（需要 JDK 21）" >&2; exit 2
fi

echo "== 工作目录: $WORK"
rm -rf "$WORK"
mkdir -p "$WORK"

# ---- 1. harness 骨架：纯 JVM Kotlin 工程，只拉 kotest + junit ----
cat > "$WORK/settings.gradle.kts" <<'EOF'
rootProject.name = "wanwen-touch-verify"
EOF

cat > "$WORK/build.gradle.kts" <<'EOF'
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.3.21"
}

repositories { mavenCentral() }

// 不用 jvmToolchain()：工具链自动探测在 Windows 上会被 JDK 版本差异绊住，
// 这里直接锁字节码目标，用当前运行 Gradle 的 JDK 编译。
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("io.kotest:kotest-runner-junit5:6.0.7")
    testImplementation("io.kotest:kotest-assertions-core:6.0.7")
}

tasks.test { useJUnitPlatform() }
EOF

cat > "$WORK/gradle.properties" <<'EOF'
org.gradle.jvmargs=-Xmx1g
kotlin.code.style=official
EOF

# ---- 2. Gradle wrapper 直接借仓库里的那份，版本与本仓库一致 ----
cp "$WRAPPER_DIR/gradlew" "$WORK/gradlew"
chmod +x "$WORK/gradlew"
[ -f "$WRAPPER_DIR/gradlew.bat" ] && cp "$WRAPPER_DIR/gradlew.bat" "$WORK/gradlew.bat"
mkdir -p "$WORK/gradle/wrapper"
cp "$WRAPPER_DIR/gradle/wrapper/gradle-wrapper.jar" "$WORK/gradle/wrapper/"
cp "$WRAPPER_DIR/gradle/wrapper/gradle-wrapper.properties" "$WORK/gradle/wrapper/"

# ---- 3. 被测源码 + 测试，保持包路径 ----
mkdir -p "$WORK/src/main/kotlin/com/osfans/trime/wanwen/touch" \
         "$WORK/src/main/kotlin/com/osfans/trime/wanwen" \
         "$WORK/src/test/kotlin/com/osfans/trime/wanwen/touch"
cp "$SRC_MAIN/touch/PointerTracker.kt" "$WORK/src/main/kotlin/com/osfans/trime/wanwen/touch/"
cp "$SRC_MAIN/touch/TouchTuning.kt"    "$WORK/src/main/kotlin/com/osfans/trime/wanwen/touch/"
cp "$SRC_MAIN/WanwenSpec.kt"           "$WORK/src/main/kotlin/com/osfans/trime/wanwen/"
cp "$SRC_TEST/touch/PointerTrackerTest.kt" "$WORK/src/test/kotlin/com/osfans/trime/wanwen/touch/"

# ---- 4. 跑测试 ----
echo "== 跑 gradlew test"
set +e
( cd "$WORK" && ./gradlew test --console=plain --no-daemon ) > "$WORK/build.log" 2>&1
status=$?
set -e
tail -5 "$WORK/build.log" || true

# ---- 5. 解析 JUnit XML ----
mkdir -p "$OUT"
total=0; fails=0; errs=0; skips=0; nxml=0
for f in "$WORK"/build/test-results/test/TEST-*.xml; do
  [ -e "$f" ] || continue
  line=$(grep -m1 '<testsuite ' "$f" || true)
  [ -n "$line" ] || continue
  nxml=$((nxml + 1))
  t=$(printf '%s' "$line" | grep -o ' tests="[0-9]*"'   | head -1 | tr -dc '0-9')
  fa=$(printf '%s' "$line" | grep -o ' failures="[0-9]*"' | head -1 | tr -dc '0-9')
  er=$(printf '%s' "$line" | grep -o ' errors="[0-9]*"'  | head -1 | tr -dc '0-9')
  sk=$(printf '%s' "$line" | grep -o ' skipped="[0-9]*"' | head -1 | tr -dc '0-9')
  total=$((total + ${t:-0})); fails=$((fails + ${fa:-0}))
  errs=$((errs + ${er:-0}));  skips=$((skips + ${sk:-0}))
done

if [ "$nxml" -gt 0 ]; then
  cp "$WORK"/build/test-results/test/TEST-*.xml "$OUT"/
fi
cp "$WORK/build.log" "$OUT/build.log"

summary="tests=$total failures=$fails errors=$errs skipped=$skips suites=$nxml gradle_exit=$status"
printf '%s\n' "$summary" > "$OUT/summary.txt"
echo "== $summary"
echo "== 证据: $OUT"

# ---- 6. 收尾 ----
if [ "$KEEP" -eq 1 ]; then
  echo "== 已保留临时目录: $WORK"
else
  rm -rf "$WORK" 2>/dev/null || true
fi

if [ "$status" -ne 0 ] || [ "$fails" -gt 0 ] || [ "$errs" -gt 0 ]; then
  echo "== 结果: FAIL" >&2
  exit 1
fi
if [ "$total" -eq 0 ]; then
  echo "== 结果: FAIL（一个用例都没跑到，检查 harness）" >&2
  exit 1
fi
echo "== 结果: PASS"
exit 0
