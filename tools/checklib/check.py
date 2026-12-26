#!/usr/bin/env python3
"""AI 优先的本机检查编排器（无 Android SDK 的手机环境）。

用法（统一入口 tools/typecheck/run.sh）：
  tools/typecheck/run.sh                      # 全量检查
  tools/typecheck/run.sh --only entry,data    # 只跑指定阶段（自动补齐依赖阶段）
  tools/typecheck/run.sh --only app --force   # 忽略内容哈希缓存，强制重编
  tools/typecheck/run.sh --list               # 列出阶段与依赖
  tools/typecheck/run.sh --format text        # 强制人类可读输出

阶段：deps → res → core → app → tests → entry → data
  deps   解析版本并确保编译器/依赖 jar 在缓存里
  res    资源 / AndroidManifest / R.kt 桩一致性自检（纯 Python）
  core   编译并运行 :core 规则断言（VerifyMain）
  app    全量 app 类型检查（0 error / 0 warning 强制）
  tests  单测源码类型检查（不运行）
  entry  录入状态机 + DraftCoordinator 离线断言
  data   数据层离线断言（迁移 / 校验 / zip 编解码 / ScoreService）
依赖：core←deps；app←core；tests←app；entry←core；data←core

AI 契约：
  - stdout 被管道/工具捕获时逐行输出 NDJSON（阶段结果一行 + 最后一行 result）。
  - 退出码：0 全部通过；1 参数错误；2 环境/网络/依赖错误；3 检查不通过
    （编译错误、Kotlin warning、断言失败）。
  - 编译产物按源文件内容哈希缓存（stamp-<stage>.json），命中时跳过编译；
    core/entry/data 仍会运行断言，tests 直接跳过。
  - 失败行的 errors[] 已从 kotlinc 日志里抽出 file/line/col/message，日志在 log 字段。
"""
import argparse
import fcntl
import glob
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TOOLS = os.path.join(ROOT, "tools")
SELF = os.path.abspath(__file__)
CACHE = os.path.abspath(os.environ.get("CACHE") or os.path.expanduser("~/.cache/gaokao-typecheck"))

MAVEN_GOOGLE = ["https://dl.google.com/dl/android/maven2", "https://maven.aliyun.com/repository/google"]
MAVEN_CENTRAL = ["https://repo1.maven.org/maven2", "https://maven.aliyun.com/repository/public"]

STAGES = {
    "deps": {"label": "依赖与编译器准备", "prereq": []},
    "res": {"label": "资源/Manifest/R 桩自检", "prereq": []},
    "core": {"label": "core 规则断言", "prereq": ["deps"]},
    "app": {"label": "app 类型检查（0 warning）", "prereq": ["deps", "core"]},
    "tests": {"label": "单测源码类型检查", "prereq": ["deps", "core", "app"]},
    "entry": {"label": "录入状态机断言", "prereq": ["deps", "core"]},
    "data": {"label": "数据层断言", "prereq": ["deps", "core"]},
}
ORDER = ["deps", "res", "core", "app", "tests", "entry", "data"]

FORCE = False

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

    def emit(self, obj):
        if self.ndjson:
            obj = dict(obj)
            obj.setdefault("t", round(time.time() - self.t0, 2))
            print(json.dumps(obj, ensure_ascii=False, separators=(",", ":")), flush=True)

    def say(self, text=""):
        if not self.ndjson:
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
        next_step="检查网络后重跑 tools/typecheck/run.sh --only deps",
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
    cmd = ["java", "-Xmx2g", "-cp", compiler_cp(), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"] + args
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
            next_step="修复上述错误后重跑 tools/typecheck/run.sh --only %s" % stage,
        )
    return out


def count_classes(out):
    return sum(1 for _, _, fn in os.walk(out) for f in fn if f.endswith(".class"))


# ---------------------------------------------------------------- 阶段实现

def stage_deps():
    for d in ("aar", "libs", "poms"):
        os.makedirs(os.path.join(CACHE, d), exist_ok=True)
    r = subprocess.run(
        [sys.executable, os.path.join(TOOLS, "typecheck", "resolve_versions.py"), ROOT, CACHE],
        capture_output=True, text=True,
    )
    if r.returncode != 0:
        tail = (r.stderr or r.stdout or "?").strip().splitlines()[-1:]
        raise EnvFailure(
            "deps", "resolve_failed", "解析依赖版本失败：%s" % (tail[0] if tail else "?"),
            next_step="检查网络或 gradle/libs.versions.toml 后重跑 tools/typecheck/run.sh --only deps",
        )
    data = json.loads(r.stdout)
    with open(os.path.join(CACHE, "resolved-versions.json"), "w", encoding="utf-8") as f:
        f.write(r.stdout)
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
    r = subprocess.run(
        [sys.executable, os.path.join(TOOLS, "typecheck", "rescheck.py"), os.path.join(ROOT, "app/src/main/res")],
        capture_output=True, text=True,
    )
    out = (r.stdout or "") + (r.stderr or "")
    log = os.path.join(CACHE, "rescheck.log")
    with open(log, "w", encoding="utf-8") as f:
        f.write(out)
    if r.returncode != 0:
        lines = [l.rstrip() for l in out.splitlines() if l.strip()]
        raise CheckFailure(
            "res", "res_invalid",
            lines[-1] if lines else "资源自检失败",
            errors=[{"message": l} for l in lines[:30]], log=log,
            next_step="修复资源/清单/R 桩问题后重跑 tools/typecheck/run.sh --only res",
        )
    return {"detail": "资源与清单自检通过"}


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
            next_step="修复断言后重跑 tools/typecheck/run.sh --only core",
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
    h = content_hash([APP_MAIN, os.path.join(TOOLS, "typecheck", "R.kt"), SELF], deps_sig() + stamp_hash("core"))
    out = os.path.join(CACHE, "out-app")
    log = os.path.join(CACHE, "app-compile.log")
    cached = fresh("app", h, out)
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        out_txt = compile_or_fail("app", [
            "-d", tmp, APP_MAIN, os.path.join(TOOLS, "typecheck", "R.kt"),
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
                next_step="清理警告后重跑 tools/typecheck/run.sh --only app",
            )
        swap_out(tmp, out)
        save_stamp("app", h, int((time.time() - t0) * 1000))
    n = count_classes(out)
    return {"detail": ("编译缓存命中；" if cached else "") + "通过，共 %d 个 class（0 warning）" % n, "cached": cached}


def stage_tests():
    files = [
        os.path.join(TEST_DATA, "DataSpec.kt"), os.path.join(TEST_DATA, "DataSpecTest.kt"),
        os.path.join(TEST_ENTRY, "EntryStateSpec.kt"), os.path.join(TEST_ENTRY, "EntryStateTest.kt"),
    ]
    h = content_hash([SELF] + files, deps_sig() + stamp_hash("app") + stamp_hash("core"))
    out = os.path.join(CACHE, "out-app-tests")
    log = os.path.join(CACHE, "tests-compile.log")
    cached = fresh("tests", h, out)
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        compile_or_fail("tests", [
            "-d", tmp,
        ] + files + [
            "-classpath", ":".join([
                libs_cp(), os.path.join(CACHE, "out-app"), os.path.join(CACHE, "out-core"),
                os.path.join(CACHE, "junit-4.13.2.jar"), os.path.join(CACHE, "hamcrest-core-1.3.jar"),
            ]),
            "-Xfriend-paths=" + os.path.join(CACHE, "out-app") + "," + os.path.join(CACHE, "out-core"),
        ] + app_plugin_args()[1:] + ["-no-stdlib", "-no-reflect", "-jvm-target", "17"], log)
        swap_out(tmp, out)
        save_stamp("tests", h, int((time.time() - t0) * 1000))
    n = count_classes(out)
    return {"detail": ("编译缓存命中；" if cached else "") + "单测源码类型检查通过（%d 个 class）" % n, "cached": cached}


ENTRY_SOURCES = [
    os.path.join(DATA, "Models.kt"), os.path.join(DATA, "Mappers.kt"),
    os.path.join(DATA, "DataMigrations.kt"), os.path.join(DATA, "AppDataValidator.kt"),
    os.path.join(DATA, "BackupCodec.kt"), os.path.join(DATA, "DataState.kt"),
    os.path.join(ENTRY, "EntryDraftState.kt"), os.path.join(ENTRY, "DraftCoordinator.kt"),
    os.path.join(ENTRY, "WheelSlots.kt"),
    os.path.join(TEST_ENTRY, "EntryStateSpec.kt"), os.path.join(TOOLS, "entrycheck", "EntryCheck.kt"),
]

DATA_SOURCES = [
    os.path.join(DATA, "Models.kt"), os.path.join(DATA, "Mappers.kt"),
    os.path.join(DATA, "DataMigrations.kt"), os.path.join(DATA, "AppDataValidator.kt"),
    os.path.join(DATA, "BackupCodec.kt"), os.path.join(DATA, "DataState.kt"),
    os.path.join(DATA, "ScoreService.kt"),
    os.path.join(TEST_DATA, "DataSpec.kt"), os.path.join(TOOLS, "datacheck", "DataCheck.kt"),
]


def run_subset(stage, sources, out_name, main_class, all_passed_marker, label):
    h = content_hash([SELF] + sources, deps_sig() + stamp_hash("core"))
    out = os.path.join(CACHE, out_name)
    log = os.path.join(CACHE, "%s-compile.log" % stage)
    cached = fresh(stage, h, out)
    t0 = time.time()
    if not cached:
        tmp = fresh_build_dir(out)
        compile_or_fail(stage, [
            "-d", tmp,
        ] + sources + [
            "-classpath", libs_cp() + ":" + os.path.join(CACHE, "out-core"),
        ] + app_plugin_args()[1:] + ["-no-stdlib", "-no-reflect", "-jvm-target", "17"], log)
        swap_out(tmp, out)
        save_stamp(stage, h, int((time.time() - t0) * 1000))
    r = subprocess.run(
        ["java", "-cp", ":".join([out, libs_cp(), os.path.join(CACHE, "out-core")]), main_class],
        capture_output=True, text=True,
    )
    run_out = (r.stdout or "") + (r.stderr or "")
    if r.returncode != 0 or all_passed_marker not in r.stdout:
        run_log = os.path.join(CACHE, "%s-run.log" % stage)
        with open(run_log, "w", encoding="utf-8") as f:
            f.write(run_out)
        lines = [l.strip() for l in run_out.splitlines() if l.strip()]
        raise CheckFailure(
            stage, "assert_failed", "%s失败" % label,
            errors=[{"message": l} for l in lines[-25:]], log=run_log,
            next_step="修复后重跑 tools/typecheck/run.sh --only %s" % stage,
        )
    return {"detail": ("编译缓存命中；" if cached else "") + "%s通过" % label, "cached": cached}


def stage_entry():
    return run_subset(
        "entry", ENTRY_SOURCES, "out-entrycheck",
        "com.gaokao.score.app.ui.entry.EntryCheck", "ALL ENTRY CHECKS PASSED", "录入状态机断言",
    )


def stage_data():
    return run_subset(
        "data", DATA_SOURCES, "out-datacheck",
        "com.gaokao.score.app.data.DataCheck", "ALL DATA CHECKS PASSED", "数据层断言",
    )


STAGE_FUNCS = {
    "deps": stage_deps, "res": stage_res, "core": stage_core, "app": stage_app,
    "tests": stage_tests, "entry": stage_entry, "data": stage_data,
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


def main(argv=None):
    global FORCE
    p = Parser(
        prog="tools/typecheck/run.sh",
        description="本机检查编排器（AI 优先：分阶段、NDJSON、退出码 0/1/2/3）",
    )
    p.add_argument("--only", help="只跑这些阶段（逗号分隔）：" + ",".join(ORDER) + "；自动补齐依赖阶段")
    p.add_argument("--force", action="store_true", help="忽略内容哈希缓存，强制重新编译")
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

    rep.emit({"event": "run", "plan": plan, "cache": CACHE})
    results = []
    exit_code = 0
    for i, name in enumerate(plan, 1):
        rep.say("==> [%d/%d] %s（%s）" % (i, len(plan), STAGES[name]["label"], name))
        t0 = time.time()
        try:
            info = STAGE_FUNCS[name]() or {}
            ms = int((time.time() - t0) * 1000)
            rec = {"stage": name, "status": "pass", "ms": ms}
            rec.update(info)
            results.append(rec)
            rep.emit(dict(event="stage", **rec))
            if not rep.ndjson:
                print("    通过 %s：%s" % (fmt_ms(ms), rec.get("detail", "")), flush=True)
        except CheckFailure as e:
            ms = int((time.time() - t0) * 1000)
            rec = {
                "stage": name, "status": "fail", "ms": ms, "code": e.code,
                "message": e.message, "errors": e.errors, "log": e.log, "next": e.next_step,
            }
            results.append(rec)
            rep.emit(dict(event="stage", **rec))
            if not rep.ndjson:
                print("    失败 %s：%s" % (fmt_ms(ms), e.message), flush=True)
                for er in e.errors[:30]:
                    if isinstance(er, dict):
                        loc = ""
                        if er.get("file"):
                            loc = "%s:%s:%s " % (er.get("file"), er.get("line", 0), er.get("col", 0))
                        print("      %s%s" % (loc, er.get("message", "")), flush=True)
                    else:
                        print("      %s" % er, flush=True)
                if e.log:
                    print("    日志：%s" % e.log, flush=True)
                if e.next_step:
                    print("    下一步：%s" % e.next_step, flush=True)
            exit_code = e.exit_code
            break

    total_ms = int((time.time() - start) * 1000)
    final = {"event": "result", "ok": exit_code == 0, "exit": exit_code, "ms": total_ms, "stages": results}
    if exit_code != 0:
        final["failedStage"] = results[-1]["stage"] if results else None
    rep.emit(final)
    if not rep.ndjson:
        if exit_code == 0:
            print("全部通过（总耗时 %s）" % fmt_ms(total_ms), flush=True)
        else:
            print("检查失败：%s（exit %d，总耗时 %s）" % (
                final.get("failedStage"), exit_code, fmt_ms(total_ms)), flush=True)
    return exit_code


if __name__ == "__main__":
    sys.exit(main())
