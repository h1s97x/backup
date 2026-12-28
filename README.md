# 备份换机（ZenKit Backup）

ZenKit 原生 Android「备份换机」MVP：把本机数据打包为带**清单**与 **SHA-256 校验**的可迁移备份文件（`.zenkitbak`），并支持校验后恢复联系人。全简体中文界面、纯本地离线，**不申请 `INTERNET` 权限**。

- 应用包名：`com.zenkit.backup`
- 版本：`0.1.0`（versionCode 1）
- 最低支持：Android 8.0（API 26），目标 API 36

## 功能

| 模块 | 说明 |
| --- | --- |
| 备份 | 联系人（vCard 3.0，始终必选）、短信、通话记录、日历事件（可选，按需申请读取权限）；打包为 `.zenkitbak` 写入 `Documents/ZenKitBackup/`（Android 9 及以下写入应用专属外部文档目录） |
| 完整性 | 归档内含 `manifest.json` 清单与 `checksums.sha256` 校验文件；逐文件 SHA-256 + 清单汇总 `payloadSha256`；导入时全部重新校验 |
| 导入 | 通过系统文件选择器（SAF）或最近本地备份选择文件 → 校验 → 预览联系人数（以及短信 / 通话记录 / 日历事件数量）→ 恢复联系人 → 展示成功 / 失败汇总与失败明细 |
| 权限引导 | 4 步分步授权说明（通讯录、短信、通话记录、日历事件），记录已尝试授权的步骤并在系统不再弹窗时引导前往系统设置 |
| 备份历史 | 列出 `Documents/ZenKitBackup/` 中的备份文件：名称、时间、大小、条目数与分类明细、清单校验值；点击可进入导入页 |
| 设置 | 主题模式（跟随系统 / 浅色 / 深色）、默认备份项（修改后同步到备份页当前勾选状态）、权限与存储说明、隐私与版本信息 |
| 外观与动效 | 浅色 / 深色主题（跟随系统或固定）、橙色 ZenKit 视觉；首页脉冲卡片、进度条、分段控件、按钮按压缩放、列表/结果切换过渡、刷新旋转、空状态漂浮光点等 |

## 权限与隐私

| 权限 | 用途 | 何时申请 |
| --- | --- | --- |
| `READ_CONTACTS` | 读取联系人导出到 `contacts.vcf` | 备份 / 恢复联系人 |
| `WRITE_CONTACTS` | 导入恢复时写入联系人 | 备份 / 恢复联系人 |
| `READ_SMS` | 读取短信导出到 `sms.json`（仅备份） | 勾选短信备份时 |
| `READ_CALL_LOG` | 读取通话记录导出到 `call_logs.json`（仅备份） | 勾选通话记录备份时 |
| `READ_CALENDAR` | 读取日历事件导出到 `calendar.json`（仅备份） | 勾选日历事件备份时 |

- **不声明 `INTERNET` 权限**，没有任何联网代码或三方网络 SDK。
- 不声明存储权限：Android 10+ 通过 MediaStore 写入 `Documents/ZenKitBackup/`；Android 8–9 写入应用专属外部文档目录，不需要额外权限。
- 备份文件只保存在本机，不上传任何服务器；`allowBackup="false"`。

## 技术栈

| 组件 | 版本 |
| --- | --- |
| Kotlin | 2.4.21 |
| Android Gradle Plugin | 9.4.1（内置 Kotlin） |
| Gradle Wrapper | 9.8.2 |
| Compose | UI/Foundation 1.7.8（动画经 material3 传递为 1.8.1）、Material3 1.4.0、activity-compose 1.13.0 |
| Lifecycle | 2.10.0 |
| `com.zenkit:common` | 0.1.0（通过 `-PzenkitCommonPath` 以 `includeBuild` 引用） |
| compileSdk / targetSdk / minSdk | 36 / 36 / 26 |
| JVM | 17 |

复用 `zenkit-common` 的设计令牌：`ZenKitColors.Accent / DarkAccent`（主色与深色主色）与 `ZenKitShapes.Card / Pill`（卡片与胶囊圆角）。主题、配色与图标均在应用内自持，未修改 `zenkit-common`。

## 工程结构

```
app/src/main/kotlin/com/zenkit/backup/
├── AppContainer.kt / BackupApplication.kt / MainActivity.kt   入口与手动依赖注入
├── domain/                纯 Kotlin 领域层（无 Android 依赖，可 JVM 单测）
│   ├── BackupModels.kt    数据类型、选择、清单、结果与设置模型
│   ├── BackupFiles.kt     文件名 / 大小 / 时间 / 校验值格式化
│   ├── VCardCodec.kt      vCard 3.0 编解码（UTF-8、CRLF、75 字节折行、转义）
│   ├── MiniJson.kt        零依赖 JSON 编解码（清单与 sms/call/calendar 载荷）
│   ├── BackupFormat.kt    .zenkitbak 打包、解析与完整性校验
│   └── BackupGateway.kt   网关与设置存储接口
├── data/                  Android 数据层
│   ├── DeviceDataSource.kt      ContactsContract / Telephony / CallLog / CalendarContract 读取
│   ├── ContactRestorer.kt       通过 RawContacts + Data 批量写入恢复联系人
│   ├── AndroidBackupFileStore.kt MediaStore（API 29+）/ 应用专属文档目录（API 26–28）读写
│   ├── AndroidBackupGateway.kt  导出、历史、校验、恢复编排
│   ├── SettingsStore.kt         SharedPreferences 持久化设置（带版本号容错）
│   ├── KeyValueStore.kt / PermissionChecker.kt / BackupFileStore.kt 抽象与实现
├── ui/
│   ├── BackupApp.kt        根界面：主题解析、底部导航（备份/导入/历史/设置）、权限引导覆盖层、Snackbar
│   ├── BackupViewModel.kt / BackupUiState.kt / BackupText.kt
│   ├── theme/BackupTheme.kt        浅色 / 深色配色、排版、形状
│   ├── components/BackupIcons.kt   自绘 Canvas 图标；BackupComponents.kt 卡片/按钮/开关/分段控件等
│   └── screen/             HomeScreen、ImportScreen、HistoryScreen、SettingsScreen、PermissionsScreen
app/src/test/kotlin/com/zenkit/backup/   JVM 单元测试（domain / data / ui）
app/src/main/res/
├── mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/  # 五档密度传统 ic_launcher.png / ic_launcher_round.png 兜底
├── mipmap-xxxhdpi/              # 432×432 自适应前景 / 背景 PNG（ic_launcher_foreground.png / ic_launcher_background.png）
└── mipmap-anydpi-v26/           # Adaptive Icon 配置（ic_launcher.xml / ic_launcher_round.xml）
```

## 构建与测试

要求：JDK 17+、Android SDK（compileSdk 36）、本机已有 `F:/gradle` 依赖缓存，以及同机 `F:/code/h1s97x/zenkit-common`。

```bash
cd F:/code/h1s97x/backup
GRADLE_USER_HOME=F:/gradle ./gradlew :app:testDebugUnitTest :app:assembleDebug \
  -PzenkitCommonPath=F:/code/h1s97x/zenkit-common --offline
```

- APK 输出：`app/build/outputs/apk/debug/app-debug.apk`
- 单元测试报告：`app/build/reports/tests/testDebugUnitTest/index.html`
- 当前单元测试覆盖：领域层（JSON、vCard 编解码与折行转义、归档打包/校验/篡改拒绝/zip-slip/版本上限）、数据层（设置编解码与容错、网关导出/历史/校验/恢复权限守卫，纯 JVM 假实现）、ViewModel（初始状态、勾选、设置持久化、导出阶段与提示、校验与恢复汇总、权限提示）。

## 备份格式（`.zenkitbak`）

`.zenkitbak` 是标准 ZIP 容器，默认文件名 `ZenKitBackup_yyyyMMdd_HHmmss.zenkitbak`。

条目顺序（未勾选的类型整项省略）：

1. `manifest.json` —— 清单：格式、版本、应用版本、创建时间、设备信息、统计数量、文件列表（路径 / 类型 / 条目数 / 字节数 / SHA-256）与 `payloadSha256`
2. `checksums.sha256` —— 文本校验清单，每行 `<sha256>  <path>`，覆盖所有载荷文件与 `manifest.json`（不包含自身）
3. `contacts.vcf` —— vCard 3.0 文本，UTF-8、CRLF 换行、长行按 75 字节折行，`,` `;` `\` 与换行按规范转义；包含 `FN`、`N`、`ORG`、`TITLE`、`TEL;TYPE=`、`EMAIL;TYPE=`、`ADR;TYPE=`、`NOTE`
4. `sms.json` —— 短信数组：`address`、`date`、`type`、`body`、`read`
5. `call_logs.json` —— 通话记录数组：`number`、`date`、`duration`、`type`、`name`
6. `calendar.json` —— 日历事件数组：`id`、`calendar`、`title`、`start`、`end`、`allDay`、`timeZone`、`rrule`、`location`、`description`、`organizer`

示例 `manifest.json`：

```json
{
  "format": "zenkitbak",
  "formatVersion": 1,
  "app": "com.zenkit.backup",
  "appVersion": "0.1.0",
  "createdAt": 1767000000000,
  "device": { "manufacturer": "Google", "model": "sdk_gphone64_x86_64", "sdkInt": 36 },
  "counts": { "contacts": 2, "sms": 1, "callLogs": 0, "calendarEvents": 0, "total": 3 },
  "files": [
    { "path": "contacts.vcf", "type": "contacts", "count": 2, "bytes": 268, "sha256": "…64 位小写十六进制…" }
  ],
  "payloadSha256": "…对每行 `path:sha256\n` 拼接结果再取 SHA-256…"
}
```

导入校验流程（`BackupFormat.inspect`）：文件非空且不超过 64 MB → 逐条目读取并限制单条目 16 MB、解压总量 64 MB、拒绝非法路径（`..`、绝对路径、反斜杠）与重复条目 → 解析并校验 `manifest.json`（格式、版本、文件类型与路径一一对应、SHA-256 长度）→ 校验每个载荷文件字节数、SHA-256 与条目数 → 拒绝未在清单中声明的数据文件 → 校验 `payloadSha256` → 按 `checksums.sha256` 校验全部文件（含 `manifest.json`）→ 解码载荷并核对统计数量。任何一步失败都会给出明确的中文失败原因，不会崩溃。

## 使用说明

1. **权限引导**：首页右上角盾牌按钮或「权限准备」卡片进入；按 4 步顺序授权（联系人必选，其余按需）。若系统不再弹窗，点击「前往系统设置」手动开启后返回刷新。
2. **备份**：在首页选择要包含的数据，点击「开始备份」；完成后展示文件名、保存位置、条目数量、文件大小、清单校验值与创建时间，并自动刷新历史。
3. **导入**：进入「导入」页 →「从文件选择」或点击最近本地备份 → 自动完成 SHA-256 校验并显示条目预览 → 点击「恢复联系人」→ 查看成功 / 失败汇总与失败明细。
4. **历史**：查看 `Documents/ZenKitBackup/` 下的备份（名称、时间、大小、条目数、清单校验值）；点击任一备份可直接进入导入页重新校验。
5. **设置**：切换主题模式、调整默认备份项（同步到备份页勾选状态）、查看权限完成度与存储说明。

## 模拟器实测

已在 Android 16（API 36）模拟器上使用 2 个测试联系人与 1 条测试短信完成「导出 → 独立校验 → 历史 → 预览 → 恢复联系人 → 清理测试数据」全流程：导出归档 1964 字节、清单 24 条（联系人 23 · 短信 1）、逐文件与汇总 SHA-256 校验通过、恢复成功 23 / 失败 0，验证后设备数据恢复至基线。完整记录与未验项见 [docs/emulator-verification.md](docs/emulator-verification.md)。

## 图标

启动图标已接入 ZenKit v2 图标包 `backup` 正式资产（胡桃棕 `#96663C` 渐变底，圆润云朵剪影 + 向上箭头镂空）：

- `mipmap-xxxhdpi/ic_launcher_foreground.png` 与 `ic_launcher_background.png`：432×432 自适应前景 / 背景层，逐字节取自 `zenkit-app-icons-v2/png/backup-foreground.png` 与 `backup-background.png`。
- `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` 与 `ic_launcher_round.png`：五档密度（48 / 72 / 96 / 144 / 192 px）传统图标兜底，由 1024 px 主图 `backup.png` 经 LANCZOS 缩放。
- `mipmap-anydpi-v26/ic_launcher.xml` 与 `ic_launcher_round.xml`：自适应图标引用 `@mipmap/ic_launcher_background` 与 `@mipmap/ic_launcher_foreground`。
- Manifest 使用 `@mipmap/ic_launcher` 与 `@mipmap/ic_launcher_round`；设置页「应用图标」一行注明来源。
- 图标包未提供 monochrome 单色层，未接入 API 33+ 主题图标；应用内界面图标（底部导航、功能图标等）仍为 `ui/components/BackupIcons.kt` 的 Canvas 自绘，与启动图标无关。

## 开源借鉴说明

动手前调研了现成的公开实现与格式规范，仅借鉴公开的设计思路与格式约定，**未复制任何第三方源码**：

| 参考对象 | 借鉴内容 | 许可 / 性质 | 代码复用 |
| --- | --- | --- | --- |
| [Open Android Backup](https://mrrfv.github.io/open-android-backup/)（[源码](https://github.com/mrrfv/open-android-backup)） | 透明 ZIP 归档 + 可读明文清单 + 逐文件校验、备份与恢复分离的整体思路 | GPL-3.0；仅参考公开文档与仓库说明，不复制代码 | 无 |
| [Swift Backup（短信与通话记录）](https://www.swiftbackup.app/features/messages-and-call-logs) | 本地多数据类型可选备份、按类型展示条目与恢复结果的产品交互思路 | 闭源商业应用；仅参考公开功能页面描述 | 无 |
| [RFC 6350（vCard 4.0）](https://www.rfc-editor.org/rfc/rfc6350) / [draft-ietf-calext-vcard4-bis-01](https://www.ietf.org/archive/id/draft-ietf-calext-vcard4-bis-01.html) | vCard 字段模型、转义、折行与 UTF-8 表示规范；实际输出为兼容性更广的 vCard 3.0（RFC 2426） | IETF 公开规范 | 规范文本 |
| [IANA vCard Elements](https://www.iana.org/assignments/vcard-elements) / [Wikipedia: vCard](https://en.wikipedia.org/wiki/VCard) | `TEL` / `EMAIL` / `ADR` 的 TYPE 取值参考 | 公开注册表与百科 | 仅参考 |
| [Open Android Backup 文档站](https://mrrfv.github.io/open-android-backup/) | 备份目录组织与恢复流程的说明文档 | 公开文档 | 仅参考 |

本应用的全部代码（Kotlin 编解码、归档校验、Compose 界面与 Canvas 图标）均为独立实现，遵循 Apache License 2.0。

## 已知限制（MVP）

- **仅恢复联系人**：短信、通话记录与日历事件当前只导出、写入备份并计入校验，不在导入时写回系统。
- 联系人恢复为逐条新建 RawContacts，不做去重 / 合并；重复导入会产生重复联系人。
- 单个备份文件上限 64 MB（单条目 16 MB）；超大备份会给出中文失败提示。
- Android 8.0–9 无法通过 MediaStore 直接写入公共 Documents，备份保存到应用专属外部文档目录（`Android/data/com.zenkit.backup/files/Documents/ZenKitBackup/`），卸载应用会一并删除。
- 文件选择器使用 `*/*`，依赖导入时对归档格式、清单与校验和的严格校验来拒绝非 `.zenkitbak` 文件。
- 仅包含中文本地化字符串，未提供其他语言与横屏专用布局（竖屏自适应）。

## 许可

[Apache License 2.0](LICENSE)
