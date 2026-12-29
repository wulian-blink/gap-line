#!/usr/bin/env python3
"""AI 优先的本机检查器（无 Android SDK 的手机环境）——tools/ 目录唯一脚本。

用法（tools/ 下只有本文件和 R.kt）：
  tools/check.py                      # 全量检查
  tools/check.py --only entry,data    # 只跑指定阶段（自动补齐依赖阶段）
  tools/check.py --only app --force   # 忽略内容哈希缓存，强制重编
  tools/check.py --jobs 2             # 并行阶段数（默认 0 = 自动）
  tools/check.py --list               # 列出阶段与依赖
  tools/check.py --format text        # 强制人类可读输出

本文件包含：版本解析（读 libs.versions.toml + Compose BOM）、资源/Manifest/R 桩自检、
依赖下载、kotlinc 调用、内容哈希缓存、NDJSON 输出，以及 entry/data 离线驱动源码（运行时写到
$CACHE/gen/）。R.kt 是给 kotlinc 的资源 id 桩，必须留在仓库里。

阶段（deps 完成后 core 接上，之后 app / entry / data 可并行；res / ui 独立）：
  deps   解析版本并确保编译器/依赖 jar 在缓存里
  res    资源 / AndroidManifest / R.kt 桩一致性自检（纯 Python）
  ui     UI 源码规则自检（裸 clickable 必须按圆角裁剪或有豁免标记，纯 Python）
  core   编译并运行 :core 规则断言（VerifyMain）
  app    全量 app 类型检查（0 error / 0 warning 强制）
  entry  录入状态机 + DraftCoordinator 离线断言（含 EntryStateSpec / EntryStateTest 源码检查）
  data   数据层离线断言（迁移 / 校验 / zip 编解码 / ScoreService；含 DataSpec / DataSpecTest）
依赖：core←deps；app/entry/data←deps+core；res/ui 无依赖。
并行：--jobs N 控制同时运行的阶段数（默认自动：3，内存不足降到 1~2）；
      前置阶段失败则依赖它的阶段标 skipped，独立阶段继续跑完并汇总错误。

AI 契约：
  - stdout 被管道/工具捕获时逐行输出 NDJSON：stage_start / stage / result 事件（按完成顺序）。
  - 退出码：0 全部通过；1 参数错误；2 环境/网络/依赖错误；3 检查不通过
    （编译错误、Kotlin warning、断言失败）。
  - 编译产物按源文件内容哈希缓存（stamp-<stage>.json），命中时跳过编译；
    core/entry/data 仍会运行断言。
  - 失败行的 errors[] 已从 kotlinc 日志里抽出 file/line/col/message，日志在 log 字段。
  - entry/data：out-app 已是最新时只编译 spec/driver 复用 out-app（快路径），否则回退子集编译。
"""
import argparse
import concurrent.futures
import fcntl
import glob
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import tomllib
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOLS = os.path.join(ROOT, "tools")
SELF = os.path.abspath(__file__)
CACHE = os.path.abspath(os.environ.get("CACHE") or os.path.expanduser("~/.cache/gaokao-typecheck"))

MAVEN_GOOGLE = ["https://dl.google.com/dl/android/maven2", "https://maven.aliyun.com/repository/google"]
MAVEN_CENTRAL = ["https://repo1.maven.org/maven2", "https://maven.aliyun.com/repository/public"]

STAGES = {
    "deps": {"label": "依赖与编译器准备", "prereq": []},
    "res": {"label": "资源/Manifest/R 桩自检", "prereq": []},
    "ui": {"label": "UI 源码规则自检", "prereq": []},
    "core": {"label": "core 规则断言", "prereq": ["deps"]},
    "app": {"label": "app 类型检查（0 warning）", "prereq": ["deps", "core"]},
    "entry": {"label": "录入状态机断言", "prereq": ["deps", "core"]},
    "data": {"label": "数据层断言", "prereq": ["deps", "core"]},
}
ORDER = ["deps", "res", "ui", "core", "app", "entry", "data"]

FORCE = False
# kotlinc 后端代码生成并行度（-Xbackend-threads）。实测 app 编译单跑 111.8s -> 97.7s；
# 只有在本次计划不会并发编译（min(jobs, 阶段宽度) == 1）时才开，并行时维持 1 免得抢核。
BACKEND_THREADS = 1

CORE_MAIN = os.path.join(ROOT, "core/src/main/kotlin/com/gaokao/score/core")
CORE_TEST = os.path.join(ROOT, "core/src/test/kotlin/com/gaokao/score/core")
APP_MAIN = os.path.join(ROOT, "app/src/main/kotlin")
APP_TEST = os.path.join(ROOT, "app/src/test/kotlin")
DATA = os.path.join(APP_MAIN, "com/gaokao/score/app/data")
ENTRY = os.path.join(APP_MAIN, "com/gaokao/score/app/ui/entry")
TEST_DATA = os.path.join(APP_TEST, "com/gaokao/score/app/data")
TEST_ENTRY = os.path.join(APP_TEST, "com/gaokao/score/app/ui/entry")


class CheckFailure(Exception):
    """检查不通过（退出码 3）。"""

    exit_code = 3

    def __init__(self, stage, code, message, errors=None, log=None, next_step=None):
        super().__init__(message)
        self.stage = stage
        self.code = code
        self.message = message
        self.errors = errors or []
        self.log = log
        self.next_step = next_step


class EnvFailure(CheckFailure):
    """环境/网络/依赖错误（退出码 2）。"""

    exit_code = 2


class Reporter:
    def __init__(self, ndjson):
        self.ndjson = ndjson
        self.t0 = time.time()
        self.lock = threading.Lock()

    def emit(self, obj):
        if self.ndjson:
            obj = dict(obj)
            obj.setdefault("t", round(time.time() - self.t0, 2))
            with self.lock:
                print(json.dumps(obj, ensure_ascii=False, separators=(",", ":")), flush=True)

    def say(self, text=""):
        if not self.ndjson:
            with self.lock:
                print(text, flush=True)


def fmt_ms(ms):
    return "%.1fs" % (ms / 1000.0)


def read_text(path, default=""):
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return default


# ---------------------------------------------------------------- 下载与依赖

def fetch(dest, rel, bases):
    if os.path.isfile(dest) and os.path.getsize(dest) > 0:
        return
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    last = None
    for base in bases:
        url = base.rstrip("/") + "/" + rel
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "gaokao-check"})
            with urllib.request.urlopen(req, timeout=60) as r:
                data = r.read()
            tmp = dest + ".part"
            with open(tmp, "wb") as f:
                f.write(data)
            os.replace(tmp, dest)
            return
        except Exception as e:  # noqa: BLE001
            last = "%s: %s" % (url, e)
    raise EnvFailure(
        "deps", "download_failed", "下载失败：%s（%s）" % (rel, last),
        next_step="检查网络后重跑 tools/check.py --only deps",
    )


def kver():
    kv = read_text(os.path.join(CACHE, "kotlin-compiler-version.txt")).strip()
    cv = read_text(os.path.join(CACHE, "coroutines-version.txt")).strip()
    return kv, cv


def stdlib_jar():
    kv, _ = kver()
    return os.path.join(CACHE, "kotlin-stdlib-%s.jar" % kv)


def compiler_cp():
    kv, cv = kver()
    return ":".join([
        os.path.join(CACHE, "kotlin-compiler-%s.jar" % kv),
        stdlib_jar(),
        os.path.join(CACHE, "kotlinx-coroutines-core-jvm-%s.jar" % cv),
        os.path.join(CACHE, "kotlin-reflect-%s.jar" % kv),
        os.path.join(CACHE, "kotlin-script-runtime-%s.jar" % kv),
        os.path.join(CACHE, "trove4j.jar"),
        os.path.join(CACHE, "annotations.jar"),
    ])


def libs_cp():
    kv, cv = kver()
    ap = read_text(os.path.join(CACHE, "android-platform.txt")).strip()
    return ":".join([
        stdlib_jar(),
        os.path.join(CACHE, "kotlinx-coroutines-core-jvm-%s.jar" % cv),
        read_text(os.path.join(CACHE, "libs-classpath.txt")).strip(),
        os.path.join(CACHE, "android-%s.jar" % ap),
    ])


def deps_sig():
    return hashlib.sha256(read_text(os.path.join(CACHE, "resolved-versions.json")).encode()).hexdigest()


# ---------------------------------------------------------------- 内容哈希缓存

def stamp_path(stage):
    return os.path.join(CACHE, "stamp-%s.json" % stage)


def stamp_hash(stage):
    try:
        return json.loads(read_text(stamp_path(stage))).get("hash", "")
    except Exception:  # noqa: BLE001
        return ""


def save_stamp(stage, h, ms):
    tmp = stamp_path(stage) + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({"hash": h, "ms": ms, "at": time.strftime("%Y-%m-%dT%H:%M:%S")}, f)
    os.replace(tmp, stamp_path(stage))


def digest_path(h, path):
    if os.path.isdir(path):
        for dp, dn, fn in os.walk(path):
            dn.sort()
            for name in sorted(fn):
                p = os.path.join(dp, name)
                h.update(os.path.relpath(p, ROOT).encode() + b"\0")
                with open(p, "rb") as fh:
                    h.update(fh.read())
                h.update(b"\0")
    else:
        h.update(os.path.relpath(path, ROOT).encode() + b"\0")
        with open(path, "rb") as fh:
            h.update(fh.read())
        h.update(b"\0")


def content_hash(paths, extra=""):
    h = hashlib.sha256()
    for p in paths:
        digest_path(h, p)
    h.update(extra.encode())
    return h.hexdigest()


def fresh(stage, h, out_dir):
    return (not FORCE) and stamp_hash(stage) == h and os.path.isdir(out_dir) and bool(os.listdir(out_dir))


def fresh_build_dir(out_dir):
    """编译先写临时目录，成功后再整体替换：失败不会破坏上一次可用的产物。"""
    tmp = out_dir + ".tmp"
    shutil.rmtree(tmp, ignore_errors=True)
    os.makedirs(tmp)
    return tmp


def swap_out(tmp, out_dir):
    shutil.rmtree(out_dir, ignore_errors=True)
    os.replace(tmp, out_dir)


# ---------------------------------------------------------------- kotlinc 与诊断

# 两种 kotlinc 诊断格式：
#   e: file:///path/File.kt:12:5 Unresolved reference: foo   （或 e: /path: (12, 5): ...）
#   /path/File.kt:12:5: error: initializer type mismatch...   （Kotlin 2.x 新格式）
DIAG_OLD_RE = re.compile(
    r"^([ew]):\s+(?:file://)?(.+?)(?::\((\d+),\s*(\d+)\)|:(\d+):(\d+)):?\s*(.*)$"
)
DIAG_NEW_RE = re.compile(r"^(.+?):(\d+):(\d+):\s+(error|warning):\s*(.*)$")


def parse_diags(text, sev=None, cap=30):
    out = []
    for line in text.splitlines():
        s = line.strip()
        if "unable to find" in s:
            continue
        m = DIAG_OLD_RE.match(s)
        if m:
            sev_ch, path, msg = m.group(1), m.group(2), m.group(7)
            line_no, col_no = m.group(3) or m.group(5), m.group(4) or m.group(6)
        else:
            m = DIAG_NEW_RE.match(s)
            if not m:
                continue
            path, line_no, col_no, msg = m.group(1), m.group(2), m.group(3), m.group(5)
            sev_ch = "e" if m.group(4) == "error" else "w"
        if sev and sev_ch != sev:
            continue
        try:
            rel = os.path.relpath(path, ROOT)
        except ValueError:
            rel = path
        out.append({"file": rel, "line": int(line_no), "col": int(col_no), "message": msg})
        if len(out) >= cap:
            break
    return out


def fallback_lines(text, cap=15):
    lines = [l.strip() for l in text.splitlines() if l.strip()]
    return [{"message": l} for l in lines[-cap:]]


def kotlinc(args, log_path):
    cmd = ["java", "-Xmx2g", "-cp", compiler_cp(), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
           "-Xbackend-threads=%d" % BACKEND_THREADS] + args
    r = subprocess.run(cmd, capture_output=True, text=True)
    out = (r.stdout or "") + (r.stderr or "")
    with open(log_path, "w", encoding="utf-8") as f:
        f.write(out)
    return r.returncode, out


def compile_or_fail(stage, args, log_path):
    code, out = kotlinc(args, log_path)
    if code != 0:
        errors = parse_diags(out, "e")
        if not errors:
            errors = fallback_lines(out)
        raise CheckFailure(
            stage, "compile_error", "kotlinc 编译失败（%d 条 error）" % len(errors),
            errors=errors, log=log_path,
            next_step="修复上述错误后重跑 tools/check.py --only %s" % stage,
        )
    return out


def count_classes(out):
    return sum(1 for _, _, fn in os.walk(out) for f in fn if f.endswith(".class"))


# ---------------------------------------------------------------- 版本解析（原 resolve_versions.py）

def parse_toml(path):
    with open(path, "rb") as f:
        return tomllib.load(f)


def fetch_url(url):
    req = urllib.request.Request(url, headers={"User-Agent": "gaokao-check"})
    with urllib.request.urlopen(req, timeout=45) as r:
        return r.read()


def fetch_bom(bom_version, cache_dir):
    os.makedirs(cache_dir, exist_ok=True)
    dest = os.path.join(cache_dir, "compose-bom-%s.pom" % bom_version)
    if not os.path.isfile(dest) or os.path.getsize(dest) == 0:
        urls = [
            "https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/%s/compose-bom-%s.pom" % (bom_version, bom_version),
            "https://maven.aliyun.com/repository/google/androidx/compose/compose-bom/%s/compose-bom-%s.pom" % (bom_version, bom_version),
        ]
        last = None
        for u in urls:
            try:
                data = fetch_url(u)
                with open(dest + ".part", "wb") as f:
                    f.write(data)
                os.replace(dest + ".part", dest)
                break
            except Exception as e:  # noqa: BLE001
                last = e
        else:
            raise RuntimeError("无法下载 Compose BOM POM：%s" % last)
    root = ET.parse(dest).getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    mapping = {}
    for d in root.findall(".//m:dependencyManagement/m:dependencies/m:dependency", ns):
        g = d.find("m:groupId", ns).text
        a = d.find("m:artifactId", ns).text
        v = d.find("m:version", ns).text
        mapping[(g, a)] = v
    return mapping


def resolve_versions(repo_root, cache_dir):
    """解析 libs.versions.toml + Compose BOM POM，返回本地检查所需的依赖清单。"""
    toml = parse_toml(os.path.join(repo_root, "gradle", "libs.versions.toml"))
    versions = toml.get("versions", {})
    kotlin = versions["kotlin"]
    coroutines = versions["coroutines"]
    serialization = versions["serialization"]
    bom_version = versions["composeBom"]
    bom = fetch_bom(bom_version, os.path.join(cache_dir, "poms"))

    def resolve_ver(g, a, v):
        if v:
            return v
        if (g, a) in bom:
            return bom[(g, a)]
        if (g, a + "-android") in bom:
            return bom[(g, a + "-android")]
        raise RuntimeError("无法在 BOM 或 catalog 中确定版本：%s:%s" % (g, a))

    # Compose / material3 / icons（KMP 工程用 -android 变体；非 KMP 老件用原坐标）
    compose_specs = [
        ("ui", "androidx.compose.ui"),
        ("ui-graphics", "androidx.compose.ui"),
        ("ui-text", "androidx.compose.ui"),
        ("ui-unit", "androidx.compose.ui"),
        ("ui-geometry", "androidx.compose.ui"),
        ("ui-util", "androidx.compose.ui"),
        ("ui-tooling-preview", "androidx.compose.ui"),
        ("foundation", "androidx.compose.foundation"),
        ("foundation-layout", "androidx.compose.foundation"),
        ("animation", "androidx.compose.animation"),
        ("animation-core", "androidx.compose.animation"),
        ("runtime", "androidx.compose.runtime"),
        ("runtime-saveable", "androidx.compose.runtime"),
        ("material3", "androidx.compose.material3"),
        ("material-icons-core", "androidx.compose.material"),
        ("material-icons-extended", "androidx.compose.material"),
    ]
    aars = [
        "androidx/core/core-ktx/{0}/core-ktx-{0}.aar".format(versions["coreKtx"]),
        "androidx/core/core/{0}/core-{0}.aar".format(versions["coreKtx"]),
        "androidx/activity/activity-compose/{0}/activity-compose-{0}.aar".format(versions["activityCompose"]),
        "androidx/activity/activity/{0}/activity-{0}.aar".format(versions["activityCompose"]),
        "androidx/lifecycle/lifecycle-runtime-ktx-android/{0}/lifecycle-runtime-ktx-android-{0}.aar".format(versions["lifecycle"]),
        "androidx/lifecycle/lifecycle-runtime-android/{0}/lifecycle-runtime-android-{0}.aar".format(versions["lifecycle"]),
        "androidx/lifecycle/lifecycle-runtime-compose-android/{0}/lifecycle-runtime-compose-android-{0}.aar".format(versions["lifecycle"]),
        "androidx/lifecycle/lifecycle-viewmodel-compose-android/{0}/lifecycle-viewmodel-compose-android-{0}.aar".format(versions["lifecycle"]),
        "androidx/lifecycle/lifecycle-viewmodel-android/{0}/lifecycle-viewmodel-android-{0}.aar".format(versions["lifecycle"]),
        "androidx/datastore/datastore-preferences-android/{0}/datastore-preferences-android-{0}.aar".format(versions["datastore"]),
        "androidx/datastore/datastore-android/{0}/datastore-android-{0}.aar".format(versions["datastore"]),
        "androidx/datastore/datastore-core-android/{0}/datastore-core-android-{0}.aar".format(versions["datastore"]),
        "androidx/savedstate/savedstate-android/1.5.0/savedstate-android-1.5.0.aar",
        "androidx/navigationevent/navigationevent-android/1.2.0/navigationevent-android-1.2.0.aar",
        "androidx/core/core-viewtree/1.0.0/core-viewtree-1.0.0.aar",
        "androidx/tracing/tracing/1.0.0/tracing-1.0.0.aar",
    ]
    for artifact, group in compose_specs:
        v = resolve_ver(group, artifact, None)
        aar_art = artifact + "-android"
        # 若 BOM 里直接存在 -android 条目或 group 属于 KMP 库，优先 -android
        if (group, aar_art) in bom or artifact in ("material3", "ui", "foundation", "animation", "runtime"):
            rel = "%s/%s/%s/%s-%s.aar" % (group.replace(".", "/"), aar_art, v, aar_art, v)
        else:
            rel = "%s/%s/%s/%s-%s.aar" % (group.replace(".", "/"), artifact, v, artifact, v)
        aars.append(rel)

    jars = [
        "androidx/annotation/annotation-jvm/1.11.0/annotation-jvm-1.11.0.jar",
        "androidx/collection/collection-jvm/1.7.0/collection-jvm-1.7.0.jar",
        "androidx/lifecycle/lifecycle-common-jvm/{0}/lifecycle-common-jvm-{0}.jar".format(versions["lifecycle"]),
        "androidx/datastore/datastore-preferences-core-jvm/{0}/datastore-preferences-core-jvm-{0}.jar".format(versions["datastore"]),
        "org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/{0}/kotlinx-serialization-json-jvm-{0}.jar".format(serialization),
        "org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/{0}/kotlinx-serialization-core-jvm-{0}.jar".format(serialization),
        "org/jetbrains/kotlinx/kotlinx-coroutines-android/{0}/kotlinx-coroutines-android-{0}.jar".format(coroutines),
    ]

    # compileSdkMinor 从 app/build.gradle.kts 解析，对应 platforms;android-<major>.<minor>
    build_kts = open(os.path.join(repo_root, "app", "build.gradle.kts"), encoding="utf-8").read()
    m_sdk = re.search(r"compileSdk\s*=\s*(\d+)", build_kts)
    m_minor = re.search(r"compileSdkMinor\s*=\s*(\d+)", build_kts)
    major = m_sdk.group(1) if m_sdk else "37"
    android_platform = major + ("." + m_minor.group(1) if m_minor else "")

    return {
        "kotlin": kotlin,
        "coroutines": coroutines,
        "serialization": serialization,
        "android_platform": android_platform,
        "aar": sorted(set(aars)),
        "jar": sorted(set(jars)),
    }


# ---------------------------------------------------------------- 资源自检（原 rescheck.py）

VALUE_TAGS = {
    "color", "string", "dimen", "style", "integer", "bool", "fraction",
    "array", "string-array", "integer-array", "plurals", "attr", "id",
}
FILE_TYPES = {
    "drawable": "drawable", "mipmap": "mipmap", "layout": "layout",
    "xml": "xml", "anim": "anim", "animator": "animator", "raw": "raw",
    "color": "color", "menu": "menu", "font": "font",
    "transition": "transition", "navigation": "navigation",
}
# @style/Theme.GaokaoScore、@android:color/transparent、@null、@+id/x、?attr/...
REF_RE = re.compile(r"@(\+?)(?!android:|null)([a-zA-Z]+)/([A-Za-z0-9_.]+)")
ITEM_TYPE_RE = re.compile(r'<item\b[^>]*\btype="([a-zA-Z-]+)"[^>]*\bname="([^"]+)"', re.S)
ITEM_NAME_FIRST_RE = re.compile(r'<item\b[^>]*\bname="([^"]+)"[^>]*\btype="([a-zA-Z-]+)"', re.S)
NAME_RE = re.compile(r'<([a-zA-Z-]+)\b[^>]*\bname="([^"]+)"', re.S)
COMMENT_RE = re.compile(r"<!--.*?-->", re.S)


def res_section(dirname):
    parts = dirname.split("-", 1)
    kind = parts[0]
    qualifier = parts[1] if len(parts) > 1 else ""
    return FILE_TYPES.get(kind), qualifier


def strip_comments(text):
    return COMMENT_RE.sub("", text)


def res_scan(res_root):
    decls = {}   # (type, qualifier, name) -> rel
    dups = []
    for dirpath, dirnames, filenames in os.walk(res_root):
        dirnames.sort()
        dirname = os.path.basename(dirpath)
        kind, qualifier = res_section(dirname)
        is_values = dirname == "values" or dirname.startswith("values-")
        if kind is None and not is_values:
            continue
        for filename in sorted(filenames):
            path = os.path.join(dirpath, filename)
            rel = os.path.relpath(path, res_root)
            if is_values:
                if not filename.endswith(".xml"):
                    continue
                text = strip_comments(open(path, encoding="utf-8", errors="replace").read())
                entries = [(t, n) for (t, n) in NAME_RE.findall(text) if t in VALUE_TAGS]
                for t, n in ITEM_TYPE_RE.findall(text):
                    entries.append((t, n))
                for n, t in ITEM_NAME_FIRST_RE.findall(text):
                    entries.append((t, n))
                for tag, name in entries:
                    key = (tag, qualifier, name)
                    if key in decls:
                        dups.append((key, decls[key], rel))
                    else:
                        decls[key] = rel
            else:
                stem = os.path.splitext(filename)[0]
                key = (kind, qualifier, stem)
                if key in decls:
                    dups.append((key, decls[key], rel))
                else:
                    decls[key] = rel
            if not is_values and filename.endswith(".xml"):
                # 非 values XML 里的 @+id/foo 也算声明了 id/foo
                text = strip_comments(open(path, encoding="utf-8", errors="replace").read())
                for plus, rtype, rname in REF_RE.findall(text):
                    if plus == "+" or rtype == "id":
                        key = ("id", "", rname)
                        decls.setdefault(key, rel)
    return decls, dups


def style_exists(name, known_styles):
    if name in known_styles:
        return True
    # Android 样式继承写法：Theme.Foo 未显式声明但声明了 Theme.Foo.Bar 时，aapt 允许 @style/Theme.Foo
    # 仅当确实存在该前缀开头的其它声明时才容忍（不能凭单个 "Theme" 放过 "Theme.GaokaoScore" 拼错）
    prefix = name + "."
    return any(s.startswith(prefix) and s != name for s in known_styles)


def check_res_refs_in_text(text, rel, decls, known, problems):
    for plus, kind, name in REF_RE.findall(text):
        if kind == "id":
            if name not in known.get("id", set()):
                problems.append((rel, "@%sid/%s" % (plus, name), "未声明的 id"))
            continue
        if kind not in known:
            # 本模块完全没有声明过该资源类型（如只引用了第三方库的 @style/... 或 @anim/...）。
            # 对 layout/drawable/mipmap/xml/string/color/style：这些都是应用自身资源类型，
            # 若模块内一种都没有却引用（如 manifest 引 @mipmap 时确有声明），报悬空。
            if kind in ("string", "color", "mipmap", "drawable", "layout", "xml", "style", "dimen"):
                problems.append((rel, "@%s/%s" % (kind, name), "模块内无该类型资源"))
            continue
        if kind == "style":
            if not style_exists(name, known[kind]):
                problems.append((rel, "@style/%s" % name, "style 不存在"))
        elif name not in known[kind]:
            problems.append((rel, "@%s/%s" % (kind, name), "资源不存在"))


def check_manifest(res_root, decls, known, problems):
    manifest = os.path.join(os.path.dirname(os.path.abspath(res_root)), "AndroidManifest.xml")
    if os.path.isfile(manifest):
        text = strip_comments(open(manifest, encoding="utf-8", errors="replace").read())
        check_res_refs_in_text(text, "../AndroidManifest.xml", decls, known, problems)
        # 校验 manifest 声明的 .MainActivity / .widget.* 类在源码中真实存在（防类改名后 Manifest 忘改）
        src_root = os.path.join(os.path.dirname(os.path.abspath(res_root)), "kotlin")
        pkg = "com.gaokao.score.app"
        for cls in re.findall(r'android:name="(\.[A-Za-z0-9_.]+)"', text):
            fqcn = pkg + cls
            rel_path = os.path.join(src_root, fqcn.replace(".", "/") + ".kt")
            if not os.path.isfile(rel_path):
                problems.append(("AndroidManifest.xml", cls, "Manifest 引用的类源码不存在"))


def check_r_stub_and_code(repo_root, declared_tuples):
    problems = []
    stub_path = os.path.join(repo_root, "tools", "R.kt")
    if not os.path.isfile(stub_path):
        problems.append(("R.kt", "桩文件不存在"))
        return problems

    declared = set((kind, name) for (kind, _q, name) in declared_tuples)

    stub_text = strip_comments(open(stub_path, encoding="utf-8").read())
    stub_entries = set()
    current_type = None
    for line in stub_text.splitlines():
        m_obj = re.match(r"\s*public object (\w+) \{", line)
        if m_obj:
            current_type = m_obj.group(1)
            continue
        if line.strip() == "}":
            current_type = None
            continue
        m_val = re.search(r"const val (\w+): Int = \d+", line)
        if m_val and current_type:
            stub_entries.add((current_type, m_val.group(1)))

    # 1. 桩里有的，res 里必须真的有（手滑往桩里加了假资源名会漏过本地类型检查、CI 才炸）
    for kind, name in sorted(stub_entries):
        if (kind, name) not in declared:
            problems.append(("tools/R.kt", "桩里的 R.%s.%s 在 res/ 中不存在" % (kind, name)))

    # 2. 代码里引用的 R.xxx.yyy 必须在桩里且真实存在于 res
    src_dir = os.path.join(repo_root, "app", "src", "main", "kotlin")
    code_refs = set()
    for dirpath, _d, files in os.walk(src_dir):
        for f in files:
            if f.endswith(".kt"):
                txt = strip_comments(open(os.path.join(dirpath, f), encoding="utf-8").read())
                for m in re.finditer(r"\bR\.(\w+)\.(\w+)\b", txt):
                    code_refs.add((m.group(1), m.group(2)))
    for kind, name in sorted(code_refs):
        if (kind, name) not in declared:
            problems.append(("app/src", "代码引用了 R.%s.%s，但 res/ 中不存在该资源" % (kind, name)))
        if (kind, name) not in stub_entries:
            problems.append(("app/src", "代码引用了 R.%s.%s，但未同步到 tools/R.kt 桩" % (kind, name)))
    return problems


def run_rescheck(roots):
    """返回 (ok, lines)：行列表与原来 rescheck.py 的打印内容一致。"""
    lines = []
    ok = True
    all_declared = set()
    for res_root in roots:
        if not os.path.isdir(res_root):
            lines.append("资源目录不存在：%s" % res_root)
            ok = False
            continue
        decls, dups = res_scan(res_root)
        if dups:
            ok = False
            lines.append("== 重复资源（aapt2 会报 Duplicate resources）==")
            for (kind, qualifier, name), first, second in dups:
                suffix = ("-" + qualifier) if qualifier else ""
                lines.append("  %s/%s%s：%s 与 %s" % (kind, name, suffix, first, second))
        known = {}
        for (kind, _qualifier, name) in decls:
            known.setdefault(kind, set()).add(name)
        problems = []
        for dirpath, dirnames, filenames in os.walk(res_root):
            dirnames.sort()
            for filename in sorted(filenames):
                if not filename.endswith(".xml"):
                    continue
                path = os.path.join(dirpath, filename)
                rel = os.path.relpath(path, res_root)
                text = strip_comments(open(path, encoding="utf-8", errors="replace").read())
                check_res_refs_in_text(text, rel, decls, known, problems)
        check_manifest(res_root, decls, known, problems)
        if problems:
            ok = False
            lines.append("== 悬空资源/清单引用 ==")
            for rel, ref, why in problems:
                lines.append("  %s：%s（%s）" % (rel, ref, why))
        all_declared |= decls.keys()

    stub_problems = check_r_stub_and_code(ROOT, all_declared)
    if stub_problems:
        ok = False
        lines.append("== R 桩与代码引用一致性 ==")
        for where, msg in stub_problems:
            lines.append("  %s：%s" % (where, msg))

    if ok:
        lines.append("资源自检通过")
    return ok, lines


# ---------------------------------------------------------------- UI 源码规则自检

# 裸 clickable / combinedClickable：涟漪与按压高亮只按节点矩形边界绘制。
# 行在 Card 的 padding 内时 Card 的 clip(shape) 裁不到它，按下去就是直角灰块。
# 规则：修饰符链里必须先 .clip(shape)，或改用 ui/components/Clickable.kt 的 clickableRow；
# 确需方形高亮的（表格单元格）在链前写 `// clickable-rect: 原因` 显式豁免。
CLICKABLE_RE = re.compile(r"\.(?:combined)?clickable\s*\(")
CLICKABLE_EXEMPT = "clickable-rect:"
CLICKABLE_WINDOW = 20


def run_uicheck(repo_root):
    """返回 [(rel, line, message)]：app UI 源码里未按圆角裁剪的裸 clickable。"""
    problems = []
    src_root = os.path.join(repo_root, "app", "src", "main", "kotlin")
    for dirpath, dirnames, filenames in os.walk(src_root):
        dirnames.sort()
        for filename in sorted(filenames):
            if not filename.endswith(".kt"):
                continue
            path = os.path.join(dirpath, filename)
            rel = os.path.relpath(path, repo_root)
            with open(path, encoding="utf-8", errors="replace") as f:
                lines = f.read().splitlines()
            for i, line in enumerate(lines):
                if not CLICKABLE_RE.search(line):
                    continue
                window = "\n".join(lines[max(0, i - CLICKABLE_WINDOW):i + 1])
                if ".clip(" in window or CLICKABLE_EXEMPT in window:
                    continue
                problems.append((
                    rel, i + 1,
                    "裸 clickable 未按圆角裁剪：改用 clickableRow/combinedClickableRow，或先 .clip(shape)",
                ))
    return problems


ENTRY_DRIVER = '''package com.gaokao.score.app.ui.entry

/** 由 tools/check.py 运行时写到 $CACHE/gen/，不要手工维护。 */
public object EntryCheck {
    @JvmStatic
    public fun main(args: Array<String>) {
        val failures = EntryStateSpec.runAll()
        if (failures.isEmpty()) {
            println("ALL ENTRY CHECKS PASSED")
        } else {
            println("FAILED (" + failures.size + "):")
            failures.forEach { println("  - " + it) }
            kotlin.system.exitProcess(1)
        }
    }
}
'''

DATA_DRIVER = '''package com.gaokao.score.app.data

/** 由 tools/check.py 运行时写到 $CACHE/gen/，不要手工维护。 */
public object DataCheck {
    @JvmStatic
    public fun main(args: Array<String>) {
        val failures = DataSpec.runAll()
        if (failures.isEmpty()) {
            println("ALL DATA CHECKS PASSED")
        } else {
            println("FAILED (" + failures.size + "):")
            failures.forEach { println("  - " + it) }
            kotlin.system.exitProcess(1)
        }
    }
}
'''


# ---------------------------------------------------------------- 阶段实现

def stage_deps():
    for d in ("aar", "libs", "poms"):
        os.makedirs(os.path.join(CACHE, d), exist_ok=True)
    try:
        data = resolve_versions(ROOT, CACHE)
    except Exception as e:  # noqa: BLE001
        raise EnvFailure(
            "deps", "resolve_failed", "解析依赖版本失败：%s" % e,
            next_step="检查网络或 gradle/libs.versions.toml 后重跑 tools/check.py --only deps",
        )
    with open(os.path.join(CACHE, "resolved-versions.json"), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    kv, cv, ap = data["kotlin"], data["coroutines"], data["android_platform"]
    with open(os.path.join(CACHE, "kotlin-compiler-version.txt"), "w", encoding="utf-8") as f:
        f.write(kv)
    with open(os.path.join(CACHE, "coroutines-version.txt"), "w", encoding="utf-8") as f:
        f.write(cv)
    with open(os.path.join(CACHE, "android-platform.txt"), "w", encoding="utf-8") as f:
        f.write(ap)

    fetch(os.path.join(CACHE, "kotlin-compiler-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-compiler/%s/kotlin-compiler-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "kotlin-stdlib-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-stdlib/%s/kotlin-stdlib-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "kotlin-reflect-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-reflect/%s/kotlin-reflect-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "kotlin-script-runtime-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-script-runtime/%s/kotlin-script-runtime-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "kotlinx-coroutines-core-jvm-%s.jar" % cv),
          "org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/%s/kotlinx-coroutines-core-jvm-%s.jar" % (cv, cv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "trove4j.jar"),
          "org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar", MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "annotations.jar"),
          "org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar", MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "aar", "plugin-compose-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-compose-compiler-plugin/%s/kotlin-compose-compiler-plugin-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "aar", "plugin-serialization-%s.jar" % kv),
          "org/jetbrains/kotlin/kotlin-serialization-compiler-plugin/%s/kotlin-serialization-compiler-plugin-%s.jar" % (kv, kv), MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "junit-4.13.2.jar"), "junit/junit/4.13.2/junit-4.13.2.jar", MAVEN_CENTRAL)
    fetch(os.path.join(CACHE, "hamcrest-core-1.3.jar"), "org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar", MAVEN_CENTRAL)

    android_jar = os.path.join(CACHE, "android-%s.jar" % ap)
    if not (os.path.isfile(android_jar) and os.path.getsize(android_jar) > 0):
        plat_zip = os.path.join(CACHE, "platform-%s.zip" % ap)
        fetch(plat_zip, "android/repository/platform-%s_r01.zip" % ap, ["https://dl.google.com"])
        with zipfile.ZipFile(plat_zip) as z:
            for name in z.namelist():
                if name.endswith("/android.jar"):
                    with z.open(name) as src, open(android_jar + ".part", "wb") as dst:
                        shutil.copyfileobj(src, dst)
                    os.replace(android_jar + ".part", android_jar)
                    break

    for rel in data["aar"]:
        fetch(os.path.join(CACHE, "aar", os.path.basename(rel)), rel, MAVEN_GOOGLE + MAVEN_CENTRAL)
    for rel in data["jar"]:
        fetch(os.path.join(CACHE, "aar", os.path.basename(rel)), rel, MAVEN_GOOGLE + MAVEN_CENTRAL)

    libs = os.path.join(CACHE, "libs")
    for path in sorted(glob.glob(os.path.join(CACHE, "aar", "*"))):
        base = os.path.basename(path)
        if base.endswith(".jar") and not base.startswith("plugin-"):
            target = os.path.join(libs, base)
            if not os.path.exists(target):
                shutil.copyfile(path, target)
        elif base.endswith(".aar"):
            target = os.path.join(libs, base[:-4] + ".jar")
            if not os.path.exists(target):
                with zipfile.ZipFile(path) as z:
                    if "classes.jar" in z.namelist():
                        with z.open("classes.jar") as src, open(target + ".part", "wb") as dst:
                            shutil.copyfileobj(src, dst)
                        os.replace(target + ".part", target)

    names = set()
    for rel in data["aar"]:
        b = os.path.basename(rel)
        names.add(b[:-4] + ".jar" if b.endswith(".aar") else b)
    for rel in data["jar"]:
        names.add(os.path.basename(rel))
    for fn in os.listdir(libs):
        if fn.endswith(".jar") and fn not in names:
            os.remove(os.path.join(libs, fn))
    cl = [os.path.join(libs, n) for n in sorted(names) if os.path.isfile(os.path.join(libs, n))]
    with open(os.path.join(CACHE, "libs-classpath.txt"), "w", encoding="utf-8") as f:
        f.write(":".join(cl))
    return {"detail": "Kotlin %s / coroutines %s / android %s，依赖就绪（%d 个 jar）" % (kv, cv, ap, len(cl))}


def stage_res():
    ok, lines = run_rescheck([os.path.join(ROOT, "app/src/main/res")])
    log = os.path.join(CACHE, "rescheck.log")
    with open(log, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    if not ok:
        raise CheckFailure(
            "res", "res_invalid",
            lines[-1] if lines else "资源自检失败",
            errors=[{"message": l} for l in lines[:30]], log=log,
            next_step="修复资源/清单/R 桩问题后重跑 tools/check.py --only res",
        )
    return {"detail": "资源与清单自检通过"}


def stage_ui():
    problems = run_uicheck(ROOT)
    log = os.path.join(CACHE, "uicheck.log")
    lines = ["%s:%d: %s" % p for p in problems]
    with open(log, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    if problems:
        raise CheckFailure(
            "ui", "ui_clickable_shape",
            "UI 源码规则失败：%d 处 clickable 未按圆角裁剪" % len(problems),
            errors=[{"file": p[0], "line": p[1], "message": p[2]} for p in problems[:30]],
            log=log,
            next_step="用 ui/components/Clickable.kt 的 clickableRow/combinedClickableRow，"
                      "或显式 .clip(shape)；表格单元格写 // clickable-rect: 原因",
        )
    return {"detail": "UI 源码规则通过"}


def stage_core():
    h = content_hash([CORE_MAIN, CORE_TEST, SELF], deps_sig())
    out = os.path.join(CACHE, "out-core")
    log = os.path.join(CACHE, "core-compile.log")
    cached = fresh("core", h, out) and os.path.isfile(os.path.join(out, "com/gaokao/score/core/VerifyMain.class"))
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        compile_or_fail("core", [
            "-d", tmp, CORE_MAIN,
            os.path.join(CORE_TEST, "CoreSpec.kt"), os.path.join(CORE_TEST, "VerifyMain.kt"),
            "-classpath", stdlib_jar(), "-no-stdlib", "-no-reflect", "-jvm-target", "17",
        ], log)
        swap_out(tmp, out)
        save_stamp("core", h, int((time.time() - t0) * 1000))
    r = subprocess.run(
        ["java", "-cp", out + ":" + stdlib_jar(), "com.gaokao.score.core.VerifyMain"],
        capture_output=True, text=True,
    )
    run_out = (r.stdout or "") + (r.stderr or "")
    if r.returncode != 0:
        run_log = os.path.join(CACHE, "core-run.log")
        with open(run_log, "w", encoding="utf-8") as f:
            f.write(run_out)
        lines = [l.strip() for l in run_out.splitlines() if l.strip()]
        raise CheckFailure(
            "core", "assert_failed", "core 规则断言失败",
            errors=[{"message": l} for l in lines[-20:]], log=run_log,
            next_step="修复断言后重跑 tools/check.py --only core",
        )
    last = (run_out.strip().splitlines() or [""])[-1]
    return {"detail": ("编译缓存命中；" if cached else "") + "断言通过（%s）" % last, "cached": cached}


def app_plugin_args():
    kv, _ = kver()
    aar = os.path.join(CACHE, "aar")
    return [
        "-Xplugin=" + os.path.join(aar, "plugin-compose-%s.jar" % kv),
        "-Xplugin=" + os.path.join(aar, "plugin-serialization-%s.jar" % kv),
    ]


def stage_app():
    h = content_hash([APP_MAIN, os.path.join(TOOLS, "R.kt"), SELF], deps_sig() + stamp_hash("core"))
    out = os.path.join(CACHE, "out-app")
    log = os.path.join(CACHE, "app-compile.log")
    cached = fresh("app", h, out)
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        out_txt = compile_or_fail("app", [
            "-d", tmp, APP_MAIN, os.path.join(TOOLS, "R.kt"),
            "-classpath", libs_cp() + ":" + os.path.join(CACHE, "out-core"),
        ] + app_plugin_args() + ["-no-stdlib", "-no-reflect", "-jvm-target", "17"], log)
        warns = parse_diags(out_txt, "w")
        if not warns:
            warns = [{"message": l} for l in out_txt.splitlines()
                     if "warning:" in l and "unable to find" not in l][:30]
        if warns:
            raise CheckFailure(
                "app", "warning", "发现 %d 条 Kotlin 编译警告（要求 0 warning）" % len(warns),
                errors=warns[:30], log=log,
                next_step="清理警告后重跑 tools/check.py --only app",
            )
        swap_out(tmp, out)
        save_stamp("app", h, int((time.time() - t0) * 1000))
    n = count_classes(out)
    return {"detail": ("编译缓存命中；" if cached else "") + "通过，共 %d 个 class（0 warning）" % n, "cached": cached}


def junit_cp():
    return ":".join([
        os.path.join(CACHE, "junit-4.13.2.jar"),
        os.path.join(CACHE, "hamcrest-core-1.3.jar"),
    ])


def app_fresh():
    """out-app 是否就是当前源码的最新编译产物（entry/data 复用它的判据）。"""
    out = os.path.join(CACHE, "out-app")
    if not os.path.isdir(out) or not os.listdir(out):
        return False
    h = content_hash([APP_MAIN, os.path.join(TOOLS, "R.kt"), SELF], deps_sig() + stamp_hash("core"))
    return stamp_hash("app") == h


ENTRY_SOURCES = [
    os.path.join(DATA, "Models.kt"), os.path.join(DATA, "Mappers.kt"),
    os.path.join(DATA, "DataMigrations.kt"), os.path.join(DATA, "AppDataValidator.kt"),
    os.path.join(DATA, "BackupCodec.kt"), os.path.join(DATA, "DataState.kt"),
    os.path.join(ENTRY, "EntryDraftState.kt"), os.path.join(ENTRY, "DraftCoordinator.kt"),
    os.path.join(ENTRY, "WheelSlots.kt"),
    os.path.join(TEST_ENTRY, "EntryStateSpec.kt"), os.path.join(TEST_ENTRY, "EntryStateTest.kt"),
]

DATA_SOURCES = [
    os.path.join(DATA, "Models.kt"), os.path.join(DATA, "Mappers.kt"),
    os.path.join(DATA, "DataMigrations.kt"), os.path.join(DATA, "AppDataValidator.kt"),
    os.path.join(DATA, "BackupCodec.kt"), os.path.join(DATA, "DataState.kt"),
    os.path.join(DATA, "ScoreService.kt"),
    os.path.join(TEST_DATA, "DataSpec.kt"), os.path.join(TEST_DATA, "DataSpecTest.kt"),
]


def run_subset(stage, sources, fast_sources, driver_name, driver_source, out_name, main_class,
               all_passed_marker, label):
    gen_dir = os.path.join(CACHE, "gen")
    os.makedirs(gen_dir, exist_ok=True)
    driver = os.path.join(gen_dir, driver_name)
    with open(driver, "w", encoding="utf-8") as f:
        f.write(driver_source)
    out_core = os.path.join(CACHE, "out-core")
    out_app = os.path.join(CACHE, "out-app")
    out = os.path.join(CACHE, out_name)
    log = os.path.join(CACHE, "%s-compile.log" % stage)
    # 两种编译方式：
    #   fast    out-app 新鲜时只编译 spec+driver，复用 out-app（-Xfriend-paths 同旧 tests 阶段）；
    #   subset  自编数据/录入子集（app 过期时的兜底；--only entry 不会拖上整个 app）。
    # 先看旧 stamp 命中哪种模式，避免"上个 run 用 subset、下个 run 发现 app 新鲜又切 fast"的白编。
    fast_ok = (not FORCE) and app_fresh()
    fast_hash = content_hash([SELF] + list(fast_sources) + [driver],
                             deps_sig() + stamp_hash("core") + stamp_hash("app") + "fast")
    subset_hash = content_hash([SELF] + list(sources) + [driver], deps_sig() + stamp_hash("core") + "subset")
    exists = os.path.isdir(out) and bool(os.listdir(out))
    st = stamp_hash(stage)
    cached = False
    mode = "subset"
    if (not FORCE) and exists:
        if st == subset_hash:
            mode, cached = "subset", True
        elif st == fast_hash and fast_ok:
            mode, cached = "fast", True
    if not cached:
        mode = "fast" if fast_ok else "subset"
    if mode == "fast":
        comp_sources = list(fast_sources) + [driver]
        classpath = ":".join([libs_cp(), out_app, out_core, junit_cp()])
        extra = ["-Xfriend-paths=" + out_app + "," + out_core]
        h = fast_hash
    else:
        comp_sources = list(sources) + [driver]
        classpath = ":".join([libs_cp(), out_core, junit_cp()])
        extra = []
        h = subset_hash
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        compile_or_fail(stage, [
            "-d", tmp,
        ] + comp_sources + [
            "-classpath", classpath,
        ] + extra + app_plugin_args()[1:] + ["-no-stdlib", "-no-reflect", "-jvm-target", "17"], log)
        swap_out(tmp, out)
        save_stamp(stage, h, int((time.time() - t0) * 1000))
    fast = mode == "fast"
    run_cp = ":".join([out, out_app, out_core, libs_cp()]) if fast else ":".join([out, libs_cp(), out_core])
    r = subprocess.run(["java", "-cp", run_cp, main_class], capture_output=True, text=True)
    run_out = (r.stdout or "") + (r.stderr or "")
    if r.returncode != 0 or all_passed_marker not in r.stdout:
        run_log = os.path.join(CACHE, "%s-run.log" % stage)
        with open(run_log, "w", encoding="utf-8") as f:
            f.write(run_out)
        lines = [l.strip() for l in run_out.splitlines() if l.strip()]
        raise CheckFailure(
            stage, "assert_failed", "%s失败" % label,
            errors=[{"message": l} for l in lines[-25:]], log=run_log,
            next_step="修复后重跑 tools/check.py --only %s" % stage,
        )
    prefix = "编译缓存命中；" if cached else ("复用 out-app 编译 spec；" if fast else "")
    return {"detail": prefix + "%s通过" % label, "cached": cached}


def stage_entry():
    return run_subset(
        "entry", ENTRY_SOURCES,
        [os.path.join(TEST_ENTRY, "EntryStateSpec.kt"), os.path.join(TEST_ENTRY, "EntryStateTest.kt")],
        "EntryCheck.kt", ENTRY_DRIVER, "out-entrycheck",
        "com.gaokao.score.app.ui.entry.EntryCheck", "ALL ENTRY CHECKS PASSED", "录入状态机断言",
    )


def stage_data():
    return run_subset(
        "data", DATA_SOURCES,
        [os.path.join(TEST_DATA, "DataSpec.kt"), os.path.join(TEST_DATA, "DataSpecTest.kt")],
        "DataCheck.kt", DATA_DRIVER, "out-datacheck",
        "com.gaokao.score.app.data.DataCheck", "ALL DATA CHECKS PASSED", "数据层断言",
    )


STAGE_FUNCS = {
    "deps": stage_deps, "res": stage_res, "ui": stage_ui, "core": stage_core, "app": stage_app,
    "entry": stage_entry, "data": stage_data,
}


# ---------------------------------------------------------------- 主流程

class Parser(argparse.ArgumentParser):
    def error(self, message):
        self.print_usage(sys.stderr)
        sys.stderr.write("%s: 参数错误：%s\n" % (self.prog, message))
        sys.exit(1)


def resolve_plan(requested):
    needed = set()

    def add(name):
        if name in needed:
            return
        for d in STAGES[name]["prereq"]:
            add(d)
        needed.add(name)

    for name in requested:
        add(name)
    return [s for s in ORDER if s in needed]


def plan_width(plan):
    """本次计划最多能同时跑几个阶段（DAG 的层宽，用来判断是否值得给编译开多线程）。"""
    levels = {}
    for s in plan:
        lvl = 0
        for p in STAGES[s]["prereq"]:
            if p in levels:
                lvl = max(lvl, levels[p] + 1)
        levels[s] = lvl
    if not levels:
        return 0
    counts = {}
    for v in levels.values():
        counts[v] = counts.get(v, 0) + 1
    return max(counts.values())


def auto_jobs():
    """默认并行度：3；MemAvailable 不足时降到 1~2，避免三个 kotlinc JVM 抢内存。"""
    jobs = 3
    try:
        with open("/proc/meminfo", encoding="utf-8") as f:
            for line in f:
                if line.startswith("MemAvailable:"):
                    avail_kb = int(line.split()[1])
                    if avail_kb < 1500 * 1024:
                        jobs = 1
                    elif avail_kb < 2500 * 1024:
                        jobs = 2
                    break
    except Exception:  # noqa: BLE001
        pass
    return max(1, min(jobs, os.cpu_count() or 1))


def main(argv=None):
    global FORCE, BACKEND_THREADS
    p = Parser(
        prog="tools/check.py",
        description="本机检查编排器（AI 优先：分阶段、NDJSON、退出码 0/1/2/3）",
    )
    p.add_argument("--only", help="只跑这些阶段（逗号分隔）：" + ",".join(ORDER) + "；自动补齐依赖阶段")
    p.add_argument("--force", action="store_true", help="忽略内容哈希缓存，强制重新编译")
    p.add_argument("--jobs", type=int, default=0,
                   help="并行阶段数；0 或缺省 = 自动（默认 3，内存不足降到 1~2）")
    p.add_argument("--format", choices=["auto", "text", "ndjson"], default="auto",
                   help="输出格式；auto = stdout 是终端用 text，否则 ndjson")
    p.add_argument("--list", action="store_true", help="列出阶段与依赖关系")
    args = p.parse_args(argv)
    FORCE = args.force

    fmt = args.format
    if fmt == "auto":
        fmt = "text" if sys.stdout.isatty() else "ndjson"
    rep = Reporter(fmt == "ndjson")

    if args.list:
        if rep.ndjson:
            rep.emit({"event": "stages", "stages": [
                {"name": s, "label": STAGES[s]["label"], "prereq": STAGES[s]["prereq"]} for s in ORDER]})
        else:
            for s in ORDER:
                pre = "、".join(STAGES[s]["prereq"]) or "无"
                rep.say("%-6s %s（依赖：%s）" % (s, STAGES[s]["label"], pre))
        return 0

    if args.only:
        requested = [s.strip() for s in args.only.split(",") if s.strip()]
        bad = [s for s in requested if s not in STAGES]
        if bad:
            sys.stderr.write("参数错误：未知阶段 %s（可用：%s）\n" % ("、".join(bad), ",".join(ORDER)))
            return 1
    else:
        requested = list(ORDER)
    plan = resolve_plan(requested)
    jobs = args.jobs if args.jobs > 0 else auto_jobs()
    jobs = max(1, min(jobs, len(plan)))
    width = plan_width(plan)
    if min(jobs, width) <= 1:
        BACKEND_THREADS = max(1, min(4, (os.cpu_count() or 1) // 2))

    for tool in ("java",):
        if shutil.which(tool) is None:
            rep.emit({"event": "result", "ok": False, "exit": 2, "failedStage": None,
                      "message": "缺少依赖：%s" % tool})
            if not rep.ndjson:
                print("缺少依赖：%s" % tool, file=sys.stderr)
            return 2

    os.makedirs(CACHE, exist_ok=True)
    start = time.time()
    lock_path = os.path.join(CACHE, ".lock")
    lock_file = open(lock_path, "w")
    try:
        fcntl.flock(lock_file, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        rep.emit({"event": "wait_lock", "lock": lock_path})
        if not rep.ndjson:
            print("另一个检查正在运行，等待锁释放……", flush=True)
        fcntl.flock(lock_file, fcntl.LOCK_EX)

    rep.emit({"event": "run", "plan": plan, "cache": CACHE, "jobs": jobs})
    if not rep.ndjson:
        print("计划：%s（并行 %d）" % (" → ".join(plan), jobs), flush=True)

    prereq_in_plan = {name: [d for d in STAGES[name]["prereq"] if d in plan] for name in plan}
    order_index = {name: i for i, name in enumerate(plan)}
    done = {}
    results = []

    def run_stage(name):
        t0 = time.time()
        rep.emit({"event": "stage_start", "stage": name})
        rep.say("[%s] 开始" % name)
        try:
            info = STAGE_FUNCS[name]() or {}
            ms = int((time.time() - t0) * 1000)
            rec = {"stage": name, "status": "pass", "ms": ms}
            rec.update(info)
        except CheckFailure as e:
            ms = int((time.time() - t0) * 1000)
            rec = {"stage": name, "status": "fail", "ms": ms, "exit": e.exit_code, "code": e.code,
                   "message": e.message, "errors": e.errors, "log": e.log, "next": e.next_step}
        return rec

    def report(rec):
        rep.emit(dict(event="stage", **rec))
        if rec["status"] == "pass":
            rep.say("[%s] 通过 %s：%s" % (rec["stage"], fmt_ms(rec["ms"]), rec.get("detail", "")))
            return
        if rec["status"] == "skipped":
            rep.say("[%s] 跳过：%s" % (rec["stage"], rec.get("reason", "前置阶段未通过")))
            return
        rep.say("[%s] 失败 %s：%s" % (rec["stage"], fmt_ms(rec["ms"]), rec["message"]))
        for er in rec.get("errors", [])[:30]:
            if isinstance(er, dict):
                loc = ""
                if er.get("file"):
                    loc = "%s:%s:%s " % (er.get("file"), er.get("line", 0), er.get("col", 0))
                rep.say("      %s%s" % (loc, er.get("message", "")))
            else:
                rep.say("      %s" % er)
        if rec.get("log"):
            rep.say("    日志：%s" % rec["log"])
        if rec.get("next"):
            rep.say("    下一步：%s" % rec["next"])

    pending = list(plan)
    running = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=jobs) as pool:
        while pending or running:
            for name in list(pending):
                if len(running) >= jobs:
                    break
                pre = prereq_in_plan[name]
                if any(done.get(d) != "pass" for d in pre):
                    continue
                pending.remove(name)
                running[pool.submit(run_stage, name)] = name
            if not running:
                if pending:
                    name = pending.pop(0)
                    rec = {"stage": name, "status": "skipped", "ms": 0, "reason": "前置阶段未通过"}
                    done[name] = "skipped"
                    results.append(rec)
                    report(rec)
                    continue
                break
            finished, _ = concurrent.futures.wait(
                list(running), return_when=concurrent.futures.FIRST_COMPLETED)
            for fut in finished:
                name = running.pop(fut)
                rec = fut.result()
                done[name] = rec["status"]
                results.append(rec)
                report(rec)

    results.sort(key=lambda r: order_index[r["stage"]])
    fails = [r for r in results if r["status"] == "fail"]
    if any(r.get("exit") == 2 for r in fails):
        exit_code = 2
    elif fails:
        exit_code = 3
    else:
        exit_code = 0

    total_ms = int((time.time() - start) * 1000)
    final = {"event": "result", "ok": exit_code == 0, "exit": exit_code, "ms": total_ms,
             "jobs": jobs, "stages": results}
    if exit_code != 0:
        final["failedStage"] = fails[0]["stage"] if fails else None
        final["failedStages"] = [r["stage"] for r in fails]
    rep.emit(final)
    if not rep.ndjson:
        if exit_code == 0:
            print("全部通过（总耗时 %s）" % fmt_ms(total_ms), flush=True)
        else:
            names = "、".join(final.get("failedStages") or []) or "?"
            print("检查失败：%s（exit %d，总耗时 %s）" % (names, exit_code, fmt_ms(total_ms)), flush=True)
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
