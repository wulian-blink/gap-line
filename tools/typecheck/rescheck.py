#!/usr/bin/env python3
"""资源与清单/R 桩自检（零第三方依赖，纯 Python）。

在本机没有 aarch64 aapt2 的前提下，尽可能把只有 aapt2 才会发现的资源错误挡在本地：
1. 重复声明：同一 res qualifier 下同名 (type, name)，或同 stem 不同扩展名的文件；
2. 悬空引用：扫描所有 res XML + **AndroidManifest.xml** 里的 `@type/name` 与 `@+id/name`；
   - 对完整 `@style/Theme.GaokaoScore` 按完整名字匹配（同时允许父样式前缀仅在文件里确有该前缀 style 时宽松，但严格查叶子）；
   - `id` 特殊处理：`@+id/x` 在 XML 内即声明了 `id/x`，`@id/x` 必须能对应到；
3. 代码引用的 `R.xxx.yyy`：对照 res 声明与 `tools/typecheck/R.kt` 桩，**桩里声明了但 res 里没有** 或
   **代码用了但桩里没写** 都会报错（防 CI 打包才炸 unresolved R 或本地桩过期）。

用法：python3 tools/typecheck/rescheck.py [res目录 ...]
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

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


def section(dirname):
    parts = dirname.split("-", 1)
    kind = parts[0]
    qualifier = parts[1] if len(parts) > 1 else ""
    return FILE_TYPES.get(kind), qualifier


def strip_comments(text):
    return COMMENT_RE.sub("", text)


def scan(res_root):
    decls = {}   # (type, qualifier, name) -> rel
    dups = []
    for dirpath, dirnames, filenames in os.walk(res_root):
        dirnames.sort()
        dirname = os.path.basename(dirpath)
        kind, qualifier = section(dirname)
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


def check_refs_in_text(text, rel, decls, known, problems):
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
        check_refs_in_text(text, "../AndroidManifest.xml", decls, known, problems)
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
    stub_path = os.path.join(repo_root, "tools", "typecheck", "R.kt")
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
            problems.append(("tools/typecheck/R.kt", "桩里的 R.%s.%s 在 res/ 中不存在" % (kind, name)))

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
            problems.append(("app/src", "代码引用了 R.%s.%s，但未同步到 tools/typecheck/R.kt 桩" % (kind, name)))
    return problems


def main(roots):
    ok = True
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    all_declared = set()
    for res_root in roots:
        if not os.path.isdir(res_root):
            print("资源目录不存在：%s" % res_root)
            ok = False
            continue
        decls, dups = scan(res_root)
        if dups:
            ok = False
            print("== 重复资源（aapt2 会报 Duplicate resources）==")
            for (kind, qualifier, name), first, second in dups:
                suffix = ("-" + qualifier) if qualifier else ""
                print("  %s/%s%s：%s 与 %s" % (kind, name, suffix, first, second))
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
                check_refs_in_text(text, rel, decls, known, problems)
        check_manifest(res_root, decls, known, problems)
        if problems:
            ok = False
            print("== 悬空资源/清单引用 ==")
            for rel, ref, why in problems:
                print("  %s：%s（%s）" % (rel, ref, why))
        all_declared |= decls.keys()

    stub_problems = check_r_stub_and_code(repo_root, all_declared)
    if stub_problems:
        ok = False
        print("== R 桩与代码引用一致性 ==")
        for where, msg in stub_problems:
            print("  %s：%s" % (where, msg))

    if ok:
        print("资源自检通过")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:] or ["app/src/main/res"]))
