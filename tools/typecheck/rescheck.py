#!/usr/bin/env python3
"""资源自检：查「aapt2 才会发现」的那两类错误。

为什么需要它：本机没有 aarch64 的 aapt2，typecheck.sh 只能做 Kotlin 类型检查，
**资源合并、名字重复、@drawable 拼错这类问题一律漏过**，只能等 CI 打包时炸。
v0.4 就踩过一次：新增 values/colors.xml 里又写了一遍 ic_launcher_background，
而 values/ic_launcher_background.xml 已经声明过同名颜色 ——
packageDebugResources 直接 "Duplicate resources"，整条 CI 挂着。

这里只做两件事（都便宜、零依赖、纯文本）：
1. **重复声明**：同一个 res 目录（同名 qualifier）里同一个 (type, name) 出现两次，
   或者同一目录下同名不同扩展名的资源文件（icon.png + icon.jpg）。
2. **悬空引用**：@drawable/x @color/x @string/x @layout/x @mipmap/x @xml/x
   在本模块的 res 里找不到对应的声明（@android: 开头的系统资源跳过）。

不做的：样式属性校验、密度/语言覆盖完整性、资源 shrink —— 那些仍归 CI 的 aapt2。
用法：python3 tools/typecheck/rescheck.py app/src/main/res ...（可传多个 res 根）
"""
import os
import re
import sys

# values/ 目录里"以 name 属性声明"的资源类型
VALUE_TAGS = {
    "color", "string", "dimen", "style", "integer", "bool", "fraction",
    "array", "string-array", "integer-array", "plurals", "attr", "id",
}
# 以文件名声明的资源类型（目录名到区段名的映射）
FILE_TYPES = {
    "drawable": "drawable", "mipmap": "mipmap", "layout": "layout",
    "xml": "xml", "anim": "anim", "animator": "animator", "raw": "raw",
    "color": "color", "menu": "menu", "font": "font",
    "transition": "transition", "navigation": "navigation",
}
REF_RE = re.compile(r"@(?!android:|null)" r"([a-zA-Z]+)/([A-Za-z0-9_.]+)")
NAME_RE = re.compile(r'<([a-zA-Z-]+)\b[^>]*\bname="([^"]+)"', re.S)


def section(dirname):
    """res/drawable-night -> ('drawable', 'night')"""
    parts = dirname.split("-", 1)
    kind = parts[0]
    qualifier = parts[1] if len(parts) > 1 else ""
    return FILE_TYPES.get(kind), qualifier


def scan(res_root):
    decls = {}   # (type, qualifier, name) -> 来源描述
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
                text = open(path, encoding="utf-8", errors="replace").read()
                # 去掉注释，否则注释里举例的 <color name="x"> 会被当成声明
                text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
                for tag, name in NAME_RE.findall(text):
                    if tag not in VALUE_TAGS:
                        continue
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
    return decls, dups


def check_refs(res_root, decls):
    """引用是否有着落。只查本模块的 res（跨模块引用这里看不到，也不该报）。"""
    known = {}
    for (kind, _qualifier, name) in decls:
        known.setdefault(kind, set()).add(name)
    dangling = []
    for dirpath, dirnames, filenames in os.walk(res_root):
        dirnames.sort()
        for filename in sorted(filenames):
            if not filename.endswith(".xml"):
                continue
            path = os.path.join(dirpath, filename)
            rel = os.path.relpath(path, res_root)
            text = open(path, encoding="utf-8", errors="replace").read()
            text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
            for kind, name in REF_RE.findall(text):
                # @style/Foo.Bar 这类允许点号的形式，按首段比
                head = name.split(".")[0]
                if kind not in known:
                    continue  # 该类型本模块没有声明，可能是别的模块的，不报
                if head not in known[kind] and name not in known[kind]:
                    dangling.append((rel, "@%s/%s" % (kind, name)))
    return dangling


def main(roots):
    ok = True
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
        dangling = check_refs(res_root, decls)
        if dangling:
            ok = False
            print("== 悬空引用（资源不存在）==")
            for rel, ref in dangling:
                print("  %s：%s" % (rel, ref))
    if ok:
        print("资源自检通过")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:] or ["app/src/main/res"]))
