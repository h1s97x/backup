# 工程化基线（Backup）

更新于 2027-01-02。记录本仓 CI、测试、覆盖率与静态检查的现状，作为后续趋势对比的基线。

构建环境：Gradle `9.8.2`、AGP `9.4.1`、Kotlin `2.4.21`、JVM `17`。

## CI（CNB）

`.cnb.yml` 在 `main.push` 下包含 `build-and-test` 与 `sync-to-github`，在 `main.pull_request` 下包含 `pull-request-check`：

- `main.push`：`build-and-test` 运行单测、构建 debug APK、ktlint 检查、Kover XML 报告与覆盖率门槛验证；全部通过后由 `sync-to-github` 同步到 GitHub 同名仓库。
- `main.pull_request`：PR 创建、重新打开或源分支推送时触发 `pull-request-check`，运行同样的单测、构建、ktlint 与覆盖率检查；不引用密钥仓库、不同步 GitHub。
- 构建环境：`ci/android.Dockerfile`（`eclipse-temurin:17-jdk-jammy` + Android cmdline-tools + `platforms;android-36`、`build-tools;36.0.0`、`platform-tools`），由 CNB 的 `docker.build` 构建并缓存。
- 公共库：通过 JitPack 坐标 `com.github.h1s97x:common:v0.1.0` 解析（`settings.gradle.kts` 中 JitPack 仓库置于首位且仅匹配该 group，腾讯镜像排除该 group），流水线不克隆 `zenkit-common`。本地如需源码联调，仍可通过 `-PzenkitCommonPath=<zenkit-common 目录>` 走 composite build。
- 命令（`build-and-test` 与 `pull-request-check` 相同）：

  ```bash
  chmod +x ./gradlew
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:ktlintCheck \
    :app:koverXmlReportDebug :app:koverVerifyDebug \
    --no-daemon --console=plain
  ```

- Gradle 缓存：声明 `gradle:/root/.gradle:copy-on-write` 数据卷。

## 本地基线（2027-01-02，0.0.5）

- `:app:testDebugUnitTest`：35 个测试类、474 项单元测试全部通过（0 失败 / 0 错误 / 0 跳过）。
- `:app:assembleDebug`：构建成功，产物 `app/build/outputs/apk/debug/app-debug.apk`（`versionName=0.0.5`、`versionCode=5`，约 11.5 MB）。
- `:app:ktlintCheck`：主源码、单测源码与 Kotlin 脚本均通过，0 项告警（本轮新增 12 个文件曾因缺少文件末尾换行被拦下，补齐后通过）。
- `:app:koverXmlReportDebug`：生成 XML 与 HTML 报告，基线见下。
- `:app:koverVerifyDebug`：通过行覆盖率不低于 33% 的门槛校验（上一轮已本地验证门槛调至 99 时任务报 `Rule violated` 并失败，随后恢复 33；本轮门槛未改动）。
- 本地命令：`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:ktlintCheck :app:koverXmlReportDebug :app:koverVerifyDebug`（本地源码联调追加 `-PzenkitCommonPath=<zenkit-common 目录>`；未运行 `gradlew --stop`，并行度受全局 `org.gradle.workers.max=2` 限制，未超过 3 路上限）。

## 覆盖率（Kover）

- 已接入 Kover Gradle 插件 `0.9.11`（`org.jetbrains.kotlinx.kover`，Apache-2.0）：版本写在 `gradle/libs.versions.toml`，根 `build.gradle.kts` 声明 `apply false`，`app/build.gradle.kts` 应用插件；未新增运行时依赖。
- 首次解析需要联网，之后可复用 Gradle 缓存；已验证与当前 Gradle `9.8.2` / Kotlin `2.4.21` / AGP `9.4.1` 兼容。
- 最低门槛：`app/build.gradle.kts` 中为 `debug` 变体配置 Kover `verify` 规则 `minBound(33)`（默认 `CoverageUnit.LINE`、`AggregationType.COVERED_PERCENTAGE`），即 `:app` debug 变体行覆盖率不得低于 33%；低于门槛时 `:app:koverVerifyDebug` 失败。该任务已纳入 CNB 的 `main.push` 与 `main.pull_request` 流水线。
- 生成报告：

  ```bash
  ./gradlew :app:koverHtmlReportDebug :app:koverXmlReportDebug
  ```

  报告位置：`app/build/reports/kover/htmlDebug/index.html`、`app/build/reports/kover/reportDebug.xml`（JaCoCo 兼容格式）。报告与验证任务会自动触发该构建变体的单元测试。
- 基线（2027-01-02，`:app` debug 变体，35 个测试类 474 项 JVM 单元测试）：

  | 指标 | 已覆盖 / 总数 | 覆盖率 |
  | --- | --- | --- |
  | 行（LINE） | 3667 / 9063 | 40.46% |
  | 指令（INSTRUCTION） | 26926 / 79539 | 33.85% |
  | 分支（BRANCH） | 2198 / 5145 | 42.72% |
  | 方法（METHOD） | 576 / 1043 | 55.23% |
  | 类（CLASS） | 169 / 224 | 75.45% |

- 本轮补充（2027-01-02，0.0.5 本地备份定位 + 照片 / 视频备份恢复 + 日历写回）：新增 6 个测试类共 89 项（`BackupFormatMediaTest` 28 项、`AndroidBackupGatewayMediaTest` 17 项、`MediaBackupTest` 15 项、`BackupViewModelAdditionalRestoreTest` 11 项、`CalendarRestoreTest` 9 项、`BackupTextTest` 9 项），并在既有类中补充 6 项（`BackupUiStateTest` +4 写回通道 / 进度互斥、`BackupSettingsCodecTest` +1 照片视频默认关闭与旧设置兼容、`ExportCheckpointTest` +1 媒体勾选参与续传匹配），单测由 379 项增至 474 项；行覆盖率由 37.61% 升至 40.46%（分母因新增生产代码由 7992 行增至 9063 行）。门槛仍为 33%，余量约 7.5 个百分点。上一轮（2027-01-01）为 CI 与覆盖率铺设：`minBound(33)` 门槛、`.cnb.yml` 的 `build-and-test` 与 `pull-request-check` 五项任务、移除骨架检查作业。
- 说明：当前只统计本地 JVM 单元测试（不含 `androidTest` / 真机插桩测试），统计范围包含 Compose UI、依赖 `Context` / `MediaStore` 的实现与 `BuildConfig` 等。剩余未覆盖行主要集中在 Compose 界面（`ui/screen` 0%、`ui/components` 0%、`ui/theme` 0%）、依赖 `Context` / `ContentResolver` / `MediaStore` / `CalendarContract` 的数据层实现（`data` 28.8%，444 / 1544 行，含本轮新增的 `AndroidMediaAssetSource` / `AndroidMediaRestoreSink` / `AndroidCalendarRestorer`）与根包装配代码（`com/zenkit/backup` 0%，含 `MainActivity` / `BuildConfig` 等），纯 JVM 单测无法触达；纯逻辑的 `domain` 包覆盖率为 96.4%（2425 / 2515 行），`ui` 包为 74.4%（798 / 1072 行）。如需继续提升需引入 Robolectric 或仪器化测试。
- 本轮未覆盖路径（如实记录）：`MediaBackup.MAX_ASSET_BYTES`（4 GB）、`MAX_TOTAL_BYTES`（64 GB）、`MAX_ASSETS`（50000）与 `BackupFormat` 的 1 GB / 4 GB / 16 MB 上限在 JVM 单测中只断言常量与判定分支，未构造真实超大文件；MediaStore / CalendarContract 的实际读写、`IS_PENDING` 公开、媒体扫描与分区存储行为全部待上机验证（见 `docs/device-verification-steps.md` 第 1.1、2.1 节）。

## 静态检查（ktlint）

- 已接入 ktlint Gradle 插件 `15.0.1`（`org.jlleitschuh.gradle.ktlint`，使用插件默认 ktlint `1.5.0`）：版本写在 `gradle/libs.versions.toml`，根 `build.gradle.kts` 声明 `apply false`，`app/build.gradle.kts` 应用插件；未额外接入 detekt。
- 配置（根 `.editorconfig`）：采用 `ktlint_code_style = intellij_idea` 对齐现有写法；`ktlint_function_naming_ignore_when_annotated_with = Composable` 允许 Compose 组件首字母大写；关闭 6 条换行类规则（`argument-list-wrapping`、`class-signature`、`comment-wrapping`、`condition-wrapping`、`function-signature`、`multiline-if-else`），其余规则全部启用。
- 为通过检查只做了不改变语义的格式化修正：12 个文件的换行/缩进与 import 排序自动格式化，`BackupMotion` 5 个 `const val` 按命名规则改为大写（如 `PAGE_MILLIS`），无逻辑改动。
- 当前基线：`./gradlew :app:ktlintCheck` **0 项告警**；`build-and-test` 与 `pull-request-check` 均已纳入。
- 后续可逐步开启上述关闭的规则并在 CI 中收紧，不建议使用 `ignoreFailures` 掩盖新告警。
