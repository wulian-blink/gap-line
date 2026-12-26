#!/usr/bin/env bash
# 本机检查总入口（AI 优先）：--only 分阶段、NDJSON、退出码 0/1/2/3。
# 实现在 tools/checklib/check.py，用法与契约见该文件头部注释。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
exec python3 "$ROOT/tools/checklib/check.py" "$@"
