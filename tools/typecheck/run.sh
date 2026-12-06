#!/usr/bin/env bash
# 串行化本机类型检查。
# 多个会话/成员同时跑 typecheck.sh 会互相删掉 $CACHE/out-* 目录，导致假失败；
# 这里用 flock 把整次检查锁成一把，排队跑。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CACHE="${CACHE:-$HOME/.cache/gaokao-typecheck}"
mkdir -p "$CACHE"
export CACHE
if command -v flock >/dev/null 2>&1; then
  exec flock "$CACHE/.lock" "$ROOT/tools/typecheck/typecheck.sh"
fi
exec "$ROOT/tools/typecheck/typecheck.sh"
