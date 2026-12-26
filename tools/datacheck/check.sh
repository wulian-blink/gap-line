#!/usr/bin/env bash
# 兼容入口：数据层离线断言（等价于 run.sh --only data，自动补 deps/core）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec "$ROOT/tools/typecheck/run.sh" --only data "$@"
