#!/usr/bin/env bash
# 串行化本机全部检查：类型检查 + core 断言 + 录入状态机 + 数据层断言。
# 多个会话/成员同时跑会互相删掉 $CACHE/out-* 目录，导致假失败；
# 这里用 flock 把整次检查锁成一把，排队跑。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
mkdir -p "$CACHE"
export ROOT CACHE
if command -v flock >/dev/null 2>&1; then
  exec flock "$CACHE/.lock" bash -c '
    set -euo pipefail
    "$ROOT/tools/typecheck/typecheck.sh"
    "$ROOT/tools/entrycheck/check.sh"
    "$ROOT/tools/datacheck/check.sh"
  '
fi
"$ROOT/tools/typecheck/typecheck.sh"
"$ROOT/tools/entrycheck/check.sh"
"$ROOT/tools/datacheck/check.sh"
