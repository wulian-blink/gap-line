#!/usr/bin/env bash
# 兼容入口：资源自检 + core 断言 + app 类型检查 + 单测源码类型检查
# （等价于 tools/typecheck/run.sh --only res,core,app,tests）。
# 推荐直接用 run.sh（支持 --only、NDJSON 输出与缓存跳过）。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec "$ROOT/tools/typecheck/run.sh" --only res,core,app,tests "$@"
