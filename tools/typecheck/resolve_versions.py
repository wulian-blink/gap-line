#!/usr/bin/env python3
"""解析 gradle/libs.versions.toml + Compose BOM POM，输出本地类型检查所需的依赖清单与编译器坐标。

让本地检查与 CI 共用**同一套版本来源**：以前 typecheck.sh / entrycheck / datacheck 各自硬编码
Kotlin、coroutines、Compose 1.13.1、material3 1.5.0……改 `libs.versions.toml` 后常常忘了改脚本，
导致“本地过、CI 炸”或“本地假红”。

输出 JSON（写到 stdout 或指定文件）：
  {
    "kotlin": "2.5.0",
    "coroutines": "1.11.0",
    "serialization": "1.13.0",
    "android_platform": "37.1",
    "aar": ["group/artifact/version/artifact-version.aar", ...],
    "jar": ["group/artifact/version/artifact-version.jar", ...],
    "extra_jars": [["文件名.jar", "maven/rel/path.jar", "central|google"], ...]
  }
"""
import json
import os
import sys
import tomllib
import urllib.request
import xml.etree.ElementTree as ET


def parse_toml(path):
    with open(path, "rb") as f:
        return tomllib.load(f)


def fetch_url(url):
    req = urllib.request.Request(url, headers={"User-Agent": "gaokao-typecheck"})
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


def resolve(repo_root, cache_dir):
    toml = parse_toml(os.path.join(repo_root, "gradle", "libs.versions.toml"))
    versions = toml.get("versions", {})
    libs = toml.get("libraries", {})
    kotlin = versions["kotlin"]
    coroutines = versions["coroutines"]
    serialization = versions["serialization"]
    bom_version = versions["composeBom"]
    bom = fetch_bom(bom_version, os.path.join(cache_dir, "poms"))

    def lib_coord(alias):
        item = libs[alias]
        if isinstance(item, str):
            g, rest = item.split(":", 1)
            a, v = rest.split(":", 1)
            return g, a, v
        g = item["group"]
        a = item.get("name", alias)
        v = item.get("version", {})
        if isinstance(v, dict):
            ref = v.get("ref")
            v = versions.get(ref) if ref else v.get("literal")
        return g, a, v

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
            aars.append(rel)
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
    import re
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
        "extra_jars": [
            ["serialization-json.jar", "org/jetbrains/kotlinx/kotlinx-serialization-json-jvm/%s/kotlinx-serialization-json-jvm-%s.jar" % (serialization, serialization), "central"],
            ["serialization-core.jar", "org/jetbrains/kotlinx/kotlinx-serialization-core-jvm/%s/kotlinx-serialization-core-jvm-%s.jar" % (serialization, serialization), "central"],
            ["coroutines-android.jar", "org/jetbrains/kotlinx/kotlinx-coroutines-android/%s/kotlinx-coroutines-android-%s.jar" % (coroutines, coroutines), "central"],
        ],
    }


if __name__ == "__main__":
    root = sys.argv[1] if len(sys.argv) > 1 else os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    cache = sys.argv[2] if len(sys.argv) > 2 else os.path.expanduser("~/.cache/gaokao-typecheck")
    print(json.dumps(resolve(root, cache), ensure_ascii=False, indent=2))
