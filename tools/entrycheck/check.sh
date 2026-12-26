#!/usr/bin/env bash
# 兼容入口：录入状态机 + DraftCoordinator 断言（等价于 run.sh --only entry，自动补 deps/core）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec "$ROOT/tools/typecheck/run.sh" --only entry "$@"
