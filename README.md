# Gaokao Score（高考分数换算 & 分数线差距）

一个用高考各科分数换算总分、对比目标分数线差距的 Android APP，用来督促自己学习。

## 核心功能（需求已对齐部分）

- **分数录入**：六科（语文 150 / 数学 150 / 英语 150 / 物理 100 / 化学 100 / 地理 100）。
  化学、地理为再选科目，**原始分与赋分两套都填**，成对存储。
- **展示口径**：默认按**赋分**计算总分和差距；设置里可切换为**原始分**口径。
- **目标分数线**：内置广东物理类 750 分制 15 档（720→440，每 20 分一档）作为默认数据；
  用户可修改数值/名称、新建、删除。
- **主视图**：只盯一个目标线 —— **严格高于当前总分的最低一档**；超过后自动进阶到下一档。
  展示总分差 + 每科差距/超出；低于目标为红、超出为绿，各按满分占比分三档深浅。
- **历史与督促**：每次录入存为一条记录；总分成趋势折线（叠加目标线）；连续记录天数与高考倒计时。
- **桌面小组件**：历史趋势图 + 当前差距 + 下一阶段目标。

详见 [docs/requirements.md](docs/requirements.md) 与基线数据 [docs/score-lines.md](docs/score-lines.md)。

## 验证

```bash
tools/check.py           # 手机/无 SDK 一键全检（flock 串行化；core 之后 app/entry/data 并行）：
                        # 1) 资源/AndroidManifest/R 桩一致性自检
                        # 2) core 规则引擎断言
                        # 3) 全量 app Kotlin/Compose 类型检查（0 error / 0 warning 强制）
                        # 4) 录入状态机与 DraftCoordinator 断言（含 EntryStateSpec/EntryStateTest 编译检查）
                        # 5) 数据迁移/校验/真 zip 导入导出断言（含 DataSpec/DataSpecTest 编译检查）

tools/check.py --only entry,data   # 只跑指定阶段（自动补 deps/core 等依赖阶段）
tools/check.py --only app --force  # 忽略内容哈希缓存强制重编
tools/check.py --jobs 2            # 并行阶段数（默认自动：3，内存不足降为 1~2）
tools/check.py --list              # 列出阶段与依赖
tools/check.py --format text       # 强制人类可读输出（默认 stdout 非终端即 NDJSON）
```

`tools/` 只有两个文件：`check.py`（全部检查逻辑）和 `R.kt`（资源 id 桩）。

退出码：`0` 全部通过、`1` 参数错误、`2` 环境/网络/依赖错误、`3` 检查不通过（编译错误 / Kotlin
warning / 断言失败）。编译产物按源文件内容哈希缓存，未改动的阶段不再重复编译；失败时 NDJSON 的
`errors[]` 已从 kotlinc 日志抽出 `file/line/col/message`。
前置阶段失败时依赖它的阶段标 skipped，独立阶段继续跑完并汇总报错（不再第一个错就整体停）。

## 开发与构建

本仓库在手机上编写，**构建请在电脑上进行**（Android Studio / Gradle），仓库同时提供 GitHub Actions 工作流产出 APK。

```bash
# 本地构建（电脑端，需 JDK 25 + Android SDK Platform 37.1）
./gradlew :app:assembleDebug
```

## 签名密钥

签名密钥**不进仓库**。本地的 `keystore/gaokao-release.jks` 和 `keystore.properties` 已在 `.gitignore` 中忽略；CI 通过 GitHub Actions secrets（`SIGN_KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`）在构建时写入，secrets 缺失时直接失败，不会回退到 runner 现生成的 debug 签名。

**强制说明**：如果将来有人要把签名密钥放进仓库，必须在本 README 这一节写明原因、风险（拿到仓库的人都能签出可覆盖安装的同名包）和适用前提，否则不要提交。

2027-01-03 已轮换签名：旧版与新签名不兼容，装新版前先在 App 里「设置 → 数据备份 → 导出 zip」，卸载旧版后再装，装好后导入 zip 恢复。
