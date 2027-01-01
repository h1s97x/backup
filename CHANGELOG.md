# 更新日志

本项目的所有重要变更都会记录在此文件，格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [0.0.5] - 2027-01-02

### 新增
- 照片 / 视频备份：新增 `MediaBackup` / `MediaPaths` / `MediaDedupe` / `DeviceMediaItem` / `MediaAssetSource` 与 `AndroidMediaAssetSource`，从 MediaStore 图片与视频集合读取元数据，逐个文件流式计算大小与 SHA-256（64 KB 缓冲，二进制内容不进内存也不落临时文件），索引写入 `media.json`、二进制按 `media/<序号>_<清洗文件名>` 流式打包；Android 10+ 使用 `RELATIVE_PATH` 并跳过其他应用尚未写完的 `IS_PENDING` 条目，Android 8–9 由 `_data` 推导相对目录；文件名与目录做防穿越 / 防非法字符清洗，设备内容 URI 不写入备份。默认不勾选（`BackupSettings.defaultMedia=false`，旧设置无该字段时同样按关闭解码），可在首页与设置页开启。索引摘要直接转小写十六进制，与打包阶段的复核口径一致（开发期新增单测曾拦下一处「对已算好的摘要再哈希一次」的实现缺陷，修正后才通过，未影响任何已发布版本）。
- 照片 / 视频恢复：`BackupFormat.streamMediaAssets` 单次流式遍历归档，先与校验时的索引逐项比对，再逐个文件写回并复核大小与 SHA-256；`AndroidMediaRestoreSink` 在 Android 10+ 以 `IS_PENDING=1` 插入、写完置 0 公开（无需存储写入权限），Android 8–9 写公共目录并通知媒体扫描（需 `WRITE_EXTERNAL_STORAGE`），失败或取消删除半成品；同名 + 同大小 + 同目录视为已存在并跳过，同名但内容不同则另起文件名，绝不覆盖本机照片；支持进度上报与取消（未处理条目不计为失败），沿用导入时输入的密码支持加密备份。
- 日历事件写回：新增 `WRITE_CALENDAR` 权限与 `CalendarRestoreSink` / `CalendarRestore` / `AndroidCalendarRestorer`，优先写入与备份同名的可写日历，无同名日历时退到本机第一个可写日历，只读日历不被选中；本机没有任何可写日历时明确失败并提示先创建 / 登录日历账号，不伪造账号、不做系统级 hack；按「日历 + 标题 + 起止时间 + 全天标记」判重跳过，重复执行不产生重复事件；重复事件按系统要求用 `RRULE` + `DURATION`，全天事件按 UTC 处理。
- 独立写回通道与界面告知：导入页展示「可写回本机」范围、缺权限提示与按通道的新增 / 跳过 / 失败汇总，写回按任务执行、显示进度并可取消，与联系人恢复 / 重新校验 / 解锁 / 回滚互斥；短信与通话记录明确标注「仅导出，暂不支持恢复」并给出原因（写回短信需成为系统默认短信应用，写回通话记录需系统级 `WRITE_CALL_LOG` 权限，普通应用无法取得）。
- 归档格式 v2：勾选照片 / 视频且确有条目时 `formatVersion=2`，新增 `media.json` 索引与 `media/` 二进制条目并全部纳入 `manifest.json` 与 `checksums.sha256` 交叉校验；不含照片 / 视频的备份仍为 v1，与旧版本完全兼容，`MAX_SUPPORTED_FORMAT_VERSION=2`，更高版本提示升级应用。新增安全上限：`media.json` 索引 16 MB、单个照片 / 视频 4 GB、一次备份照片 / 视频总量 64 GB、最多 50000 个条目。
- 照片 / 视频续传：媒体索引纳入导出检查点（`ExportCheckpoint.selection.media` 与 `resume-<id>-media.tmp`），续传时校验数量与 SHA-256 后复用，不重新遍历相册；索引与设备条目数不一致时拒绝复用并提示重新备份；索引构建中途取消时整体丢弃本次索引，避免生成缺照片的备份。
- 单元测试：新增 `BackupFormatMediaTest`（28 项）、`AndroidBackupGatewayMediaTest`（17 项）、`MediaBackupTest`（15 项）、`BackupViewModelAdditionalRestoreTest`（11 项）、`CalendarRestoreTest`（9 项）、`BackupTextTest`（9 项），并在 `BackupUiStateTest`（+4）、`BackupSettingsCodecTest`（+1）、`ExportCheckpointTest`（+1）补充写回通道、默认关闭与旧版兼容用例；单测由 379 项增至 **474 项**（35 个测试类）。

### 变更
- **定位调整为「本地备份」**：README 标题与简介、CHANGELOG、界面文案与验收文档统一去掉「换机 / 迁移」表述（`app_name` 已为「本地备份」）；README 新增「能备份什么、能恢复什么」对照表，如实写明可备份 / 可恢复范围与不可恢复项及原因。应用不做设备间迁移、不上传云端、不代替系统短信 / 通话记录应用，也不为写回短信 / 通话记录绕过权限限制。
- 权限清单新增 `WRITE_CALENDAR`、`READ_MEDIA_IMAGES`、`READ_MEDIA_VIDEO`、`READ_EXTERNAL_STORAGE`（`maxSdkVersion=32`）、`WRITE_EXTERNAL_STORAGE`（`maxSdkVersion=28`）；权限引导按系统版本细分照片 / 视频读取权限与日历写回权限，仍不声明 `INTERNET`。
- 备份任务阶段新增「读取照片 / 视频」，进度分数与阶段文案同步更新；`DataType` 新增 `MEDIA`（`restorable=true`）与 `exportOnlyReason`，`BackupPermissions.forRestore` 按 SDK 拆分媒体写回权限。
- README / `docs/ENGINEERING.md` 同步 0.0.5 基线：35 个测试类 / 474 项单测，行覆盖率 **40.46%**（3667 / 9063）、指令 33.85%、分支 42.72%、方法 55.23%、类 75.45%；Kover 行覆盖率门槛保持 **33%** 不变（余量约 7.5 个百分点）。`docs/device-verification-steps.md` 新增第 1.1（照片 / 视频备份）与 2.1（日历与照片视频写回）验收小节，`docs/emulator-verification.md` 保留 0.1.0 历史原文并加注定位变更说明、补充第 7 节待验证项。
- 版本号步进到 `0.0.5`（`VERSION_NAME=0.0.5`，`VERSION_CODE=5`），只改 `gradle.properties`，不动包名与共享库坐标。

### 验证
- 本轮已完成验证：JVM 单元测试 **474 项全部通过**（0 失败 / 0 错误 / 0 跳过）；`:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:ktlintCheck`、`:app:koverXmlReportDebug`、`:app:koverVerifyDebug` 全部成功（`BUILD SUCCESSFUL`），行覆盖率 40.46% 不低于 33% 门槛；APK 产物 `app/build/outputs/apk/debug/app-debug.apk`（`versionName=0.0.5`、`versionCode=5`，约 11.5 MB）。ktlint 首轮曾拦下 12 个新增文件缺少末尾换行，补齐后 0 告警。
- **未上机验证**：本轮未开模拟器、未上真机。MediaStore 读取与写回（`IS_PENDING` 公开、媒体扫描、分区存储与 Android 8–9 公共目录）、CalendarContract 实际写入与日历选择、写回通道交互与互斥提示、续传复用索引、超大文件安全上限（4 GB / 64 GB / 50000 个，JVM 单测只断言常量与判定分支）、大备份内存与临时文件清理，全部待按 `docs/device-verification-steps.md` 第 1.1、2.1 节逐项验收。
- CNB 流水线实跑结果需在推送 `main` 后到服务端核对。

### 计划
- 详情见 [TODO.md](TODO.md)。

## [0.0.4] - 2027-01-01

### 新增
- CI 与覆盖率门禁：`.cnb.yml` 新增 `main.pull_request` 流水线 `pull-request-check`，PR 创建、重新打开或源分支推送时运行单测、debug 构建、ktlint 检查与 Kover 覆盖率报告 / 门槛校验，不引用密钥、不同步 GitHub；`main.push` 的 `build-and-test` 同步补齐 Kover 报告与门槛校验任务，`sync-to-github` 仍只在 `main.push` 执行；移除原有骨架文件存在性检查作业（`backup-skeleton-check` / `backup-pr-skeleton-check`）。
- Kover 行覆盖率门槛：`app/build.gradle.kts` 为 debug 变体配置验证规则，行覆盖率不得低于 33%（当前基线 37.61%，3006 / 7992 行），低于门槛时 `koverVerifyDebug` 失败。

### 变更
- README 新增「CI 与覆盖率」章节，同步更新 `docs/ENGINEERING.md` 的 CI 命令、覆盖率门槛与基线数据（29 个测试类 / 379 项单测）；不改变业务功能，不新增运行时依赖。
- 版本号步进到 `0.0.4`（`VERSION_NAME=0.0.4`，`VERSION_CODE=4`）。

### 验证
- 本轮已完成验证：JVM 单元测试 379 项全部通过（未新增测试、未改业务代码），`:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:ktlintCheck`、`:app:koverXmlReportDebug`、`:app:koverVerifyDebug` 均成功；行覆盖率 37.61%（3006 / 7992 行）不低于 33% 门槛，并验证门槛调至 99 时 `koverVerifyDebug` 报 `Rule violated` 失败。
- CNB 流水线实际执行结果需在下一次推送 `main` 与提 PR 后到服务端核对；本轮未改业务功能，无新增上机验收项。

### 计划
- 详情见 [TODO.md](TODO.md)。

## [0.0.3] - 2026-12-31

### 变更
- 备份历史一键校验：历史卡片新增「校验」操作，直接调用网关 `inspect` 逐文件 SHA-256 校验并交叉核对清单，不进入导入流程也不改动导入状态；完成后在卡片显示结果行（通过时展示条目数与大小、失败展示中文原因、加密备份显示「已加密」并提示进入导入页输入密码）；校验中按钮显示「校验中…」并禁用，恢复中、导入校验中或已有校验在途时拦截；刷新历史时清理已移除备份的校验结果与在途状态。新增 `HistoryVerification` / `HistoryVerificationStatus` 与 `BackupViewModelHistoryVerifyTest`（9 项）。
- 宽屏适配：新增 `CONTENT_MAX_WIDTH_DP`（600dp）与 `contentColumnWidthDp`，横屏 / 折叠屏展开 / 平板下主内容列与底部悬浮导航限制最大宽度并居中，手机竖屏宽度保持不变；`UiMetricsTest` 新增 2 项用例。多尺寸上机核对仍待验收。
- API 33+ 主题图标：`mipmap-anydpi-v26` 的 `ic_launcher.xml` / `ic_launcher_round.xml` 新增 `<monochrome>` 单色层，复用现有纯白剪影前景 PNG（白色 + alpha 箭头镂空）作为 alpha 掩码，无需新增位图素材；低版本系统忽略该标签，不影响原有图标；桌面实际着色效果待上机核对。

### 验证
- 本轮已完成验证：JVM 单元测试 379 项全部通过（较 0.0.2 新增 `BackupViewModelHistoryVerifyTest` 9 项、`UiMetricsTest` 2 项），`:app:testDebugUnitTest`、`:app:assembleDebug` 与 `:app:ktlintCheck` 均成功。
- 历史一键校验交互、宽屏居中布局与主题图标单色层桌面效果仅经 JVM 单元测试与资源编译校验，未做上机 / 模拟器实测（按约定本轮不开模拟器、不建 AVD），验收步骤已补充到 [docs/device-verification-steps.md](docs/device-verification-steps.md)。

### 计划
- 详情见 [TODO.md](TODO.md)。

## [0.0.2] - 2026-12-31

### 变更
- 备份内容可选：联系人、短信、通话记录、日历事件四项均可独立勾选（至少保留一项），导出只读取并打包所选类别条目与对应清单，设置页默认备份项同步支持联系人；导入兼容全类别旧备份与任意子集，不含联系人的备份可正常校验预览并提示无需恢复联系人。已新增 / 更新 `BackupSelection`、`BackupSettings` 编解码、网关权限校验、首页 / 设置页开关与单测。
- 备份加密：新增 `BackupCrypto` 认证加密外层容器（`ZENKITENC1` 头 + AES-256-CTR 密文 + HMAC-SHA256 认证标签，PBKDF2WithHmacSHA256 120000 次迭代派生密钥，encrypt-then-MAC），首页可开启「密码加密备份」并两次确认密码（至少 4 位）；导入时自动识别加密备份并提示输入密码解锁，空密码 / 错误密码给出明确提示并可重试，密文或标签被篡改 / 截断时提示加密备份已损坏；旧版未加密 `.zenkitbak` 自动识别并保持兼容，不因携带密码受影响。密码仅透传网关、不保存在应用状态或 `SavedStateHandle`，进程重建后重新提示输入；加密备份历史条目无法读取明文清单时回退文件元数据（条目数与校验值留空）；新增 `BackupCryptoTest`（13 项）、`BackupFormatEncryptionTest`（7 项）及网关 / ViewModel 加密用例。
- 界面按 ZenKit v2（ColorOS 风格）标准升级：补全语义色与分层容器色板（浅色 / 深色）、卡片 24dp / 行 20dp / 标签 12dp / 胶囊 999dp 圆角、系统栏透明与冷启动窗口底色（`values` / `values-night` 资源）；统一按压回弹弹簧、触感反馈与点击热区（`tappable`），列表与卡片错峰入场（`staggeredAppear`），标签切换按方向滑动淡入，导入 / 历史 / 权限页内容切换统一淡入放大过渡，底部导航改为悬浮圆角胶囊。
- 首页、导入、历史、设置与权限引导页补齐骨架屏加载态（导入校验、历史读取）、流光进度条、数字滚动统计与恢复结果三联统计；固定高度按钮与分段控件随系统字体缩放适度增高（上限 1.5 倍）。
- 联系人恢复新增去重：按规范化姓名与号码判断，本机已存在及本批次已恢复的联系人默认跳过而不重复写入（号码重合即视为同一联系人；姓名仅在至少一侧无号码时参与比较）；`RestoreSummary` 新增 `skipped`，恢复提示与导入结果卡片展示新增 / 跳过 / 失败三项统计。
- 联系人覆盖恢复改为字段级合并：新增纯 Kotlin 的 `ContactFieldMerger` 与 `ContactFieldMergerTest`，覆盖更新时读取本机首个 RawContact 的字段快照，只更新变化的姓名 / 单位 / 备注并追加去重后的号码 / 邮箱 / 地址，备份空白字段保留本机原值，不再删除整个 RawContact 的管理字段，头像、分组等未管理字段与其它账户 RawContact 保持不变。
- 大备份改为流式 ZIP：保持 `.zenkitbak` v1 单文件格式兼容（不做分卷），导出时各载荷条目流式写入临时文件并同步计算大小与 SHA-256，再流式打包到目标输出（新增 `BackupFormat.writeArchive` / `WrittenArchive`，`VCardCodec.write` 支持逐条追加），MediaStore 与旧版目录均直接写输出流并在失败时清理半成品；解除 64 MB 整文件与 16 MB 单条目上限，改为防压缩炸弹安全上限（单条目 1 GB、单次导入解压总量 4 GB、校验清单 4 MB）。导入校验（`BackupFormat.inspect(InputStream, …)`）逐条目流式解压到临时目录并校验，结束后清理临时文件，不再把整块归档读入内存；另存到其他位置改为 64 KB 缓冲流式复制。新增 `BackupFormatStreamingTest`（5 项）覆盖流式写入一致性、临时文件清理、超过旧 64 MB / 16 MB 限制及损坏 / 非法路径检测，移除旧的超限失败用例；设置页空间上限说明同步更新。单个数据条目校验通过后解码为内存列表仍按该条目明文大小占用内存，大备份实际表现待真机验证。
- 导入恢复增强：预览卡片新增联系人明细列表（最多展示 5 条姓名 / 号码 / 邮箱 / 单位，其余提示一并处理）；新增「跳过已存在 / 覆盖已存在」恢复策略，覆盖时对本机首个 RawContact 按字段合并写入并保留头像、分组与其它 RawContact 等本机字段，备份内重复条目仍跳过，`RestoreSummary` 新增 `updated` 与 `cancelled`；恢复过程实时展示进度条与已处理 / 总数并支持「取消恢复」，取消后未处理条目不记为失败，结果卡片区分完成、部分完成、全部跳过与已取消。
- 完整性校验增强：`checksums.sha256` 与 `manifest.json` 独立交叉校验，校验清单路径必须恰好等于 `manifest.json` 与清单声明的数据文件（拒绝缺行、多行与未声明条目），增加 `manifest.json` 自身哈希校验，清单与校验值、实际内容三者必须一致；补充 formatVersion 0 / 2、CRLF、大写十六进制、二进制标记 `*`、格式错误 / 重复行、声明文件缺失等兼容与异常用例。
- 设置新增「动态取色（Material You）」可选开关（默认关闭，Android 12 以下禁用并提示，开启后主视觉渐变与光晕跟随系统主色）；备份完成卡片新增「另存到其他位置 / SD 卡」，通过系统文件选择器选择目标位置并复制归档内容。
- 备份历史支持重命名与删除：历史卡片新增「重命名」「删除」操作与二次确认对话框；重命名自动清洗非法字符并补全 `.zenkitbak` 后缀，重名或无效输入给出明确提示；删除仅移除本机备份文件，不影响系统里的原始数据；MediaStore 与旧版目录文件均支持。
- 用户可见的备份目录与文件名去掉 ZenKit 前缀：新备份写入 `Documents/Backup/`、文件名前缀 `Backup_`；旧版 `Documents/ZenKitBackup/` 目录与 `ZenKitBackup_*.zenkitbak` 文件继续被列出并可正常读取恢复。
- 启动图标接入 ZenKit v2 图标包 `backup` 正式资产（胡桃棕 #96663C，圆润云朵剪影 + 向上箭头镂空）：432×432 自适应前景 / 背景 PNG（`mipmap-xxxhdpi`）、五档密度 `ic_launcher.png` / `ic_launcher_round.png` 兜底与 `mipmap-anydpi-v26` 自适应配置，移除原有占位矢量 drawable；设置页「应用图标」说明同步更新；图标包未提供 monochrome 单色层，未接入 API 33+ 主题图标。
- 健壮性修复：恢复联系人进行中时拦截导入校验与清除选择并提示，避免清掉当前进度与结果；导入校验与历史刷新增加请求代次，连续选择多个文件或并发刷新时只采纳最后一次请求的结果，较早的慢请求不会覆盖新状态；「另存到其他位置」在历史缓存未刷新时主动重新拉取定位刚导出的文件，找不到或异常时给出明确提示；取消恢复提示的未处理条数做不小于 0 的保护。
- 测试覆盖补强：新增 `BackupFilesTest`、`AndroidBackupGatewayEdgeTest`、`BackupModelsTest` 与 `BackupUiStateTest`，扩充 vCard、归档格式、联系人去重、JSON、设置编解码与界面度量用例，纯逻辑层单测由 79 项增至 165 项。
- 进程重建状态恢复：ViewModel 接入 `SavedStateHandle`，持久化备份勾选项、恢复策略、已校验备份 id 与最近一次恢复汇总（含失败明细）；进程被回收后重建自动恢复选择、策略并在重新校验后还原预览与汇总，文件被删除或校验失败、清除选择、重新选择文件与恢复开始时同步清理持久化状态。
- 任务化备份与续传：备份改为任务模型（`BackupTask` / `TaskStage`，阶段含读取联系人、短信、通话记录、日历、打包与保存），网关按阶段上报进度、条目数与状态并支持取消；新增导出检查点（`ExportCheckpoint` / `FileExportCheckpointStore`），取消或中断后保留已完成类别与 `resume-*` 续传暂存文件，再次以相同勾选项导出时先校验再复用（不再重复读取设备数据），勾选项变化时自动清理旧检查点与暂存文件；首页可主动放弃续传。
- 备份校验信息：新增 `BackupVerification`（条目清单、条目数、大小、SHA-256 与整包校验值），导出完成卡片与导入预览均可展示校验清单，并支持恢复前重新校验。
- 恢复预演：新增 `RestorePlanner` / `RestorePlan` / `RestorePlanItem`，恢复前只读预演将新增 / 覆盖 / 冲突 / 跳过的条目、变更字段与受影响的账户与应用；包含覆盖或冲突时需二次确认后才写入，预演失败时禁止恢复并给出原因。
- 任务化恢复、失败项重试与回滚：新增 `RestoreJournal`（逐条状态）、`RestoreUndoLog`（新增联系人与被覆盖字段的撤销记录）、`RestoreTaskState` 与 `PreferencesRestoreTaskStore` 持久化；恢复失败或取消后可只重试失败项（已完成部分不重做、不丢进度），可回滚本次恢复（删除新增联系人、还原被覆盖字段、删除新增的号码 / 邮箱 / 地址行），删除与覆盖类操作均需二次确认；未完成的恢复任务在重新打开应用时提示并可回滚。
- 界面：首页新增备份任务阶段进度、取消备份、未完成备份续传卡片与校验清单；导入页新增预演结果卡片、二次确认对话框、恢复任务阶段进度、失败项重试、回滚与回滚结果、上次恢复任务卡片与恢复前重新校验入口。
- 验收文档：新增 [docs/device-verification-steps.md](docs/device-verification-steps.md)，按导出、导入恢复、界面适配与工程自动化整理仍需真机 / 模拟器确认的验收步骤；本轮补充任务续传、校验信息、恢复预演、失败重试与回滚的验收步骤，并把「CI 运行单元测试」条目更新为核对流水线实跑结果。

### 验证
- 本轮已完成验证：JVM 单元测试 212 项全部通过（`AndroidBackupGatewayTest` 13、`AndroidBackupGatewayEdgeTest` 9、`BackupSettingsCodecTest` 7、`BackupCryptoTest` 13、`BackupFilesTest` 9、`BackupFormatEncryptionTest` 7、`BackupFormatStreamingTest` 5、`BackupFormatTest` 32、`BackupModelsTest` 10、`ContactDedupeTest` 18、`ContactFieldMergerTest` 9、`MiniJsonTest` 14、`VCardCodecTest` 19、`BackupUiStateTest` 6、`BackupViewModelTest` 35、`UiMetricsTest` 6），`:app:testDebugUnitTest`、`:app:assembleDebug` 与 `:app:ktlintCheck` 均成功。加密用例覆盖密码校验、流式加解密往返（含大载荷与逐字节读取）、随机盐 / nonce、错误密码 / 缺失密码区分、密文 / 标签篡改与截断检测、畸形头部拒绝、旧明文 ZIP 兼容、选中子集加密归档与网关 / ViewModel 密码提示和状态恢复；其余边界用例覆盖联系人字段级合并（覆盖 / 保留 / 去重 / 新增计划）、流式 ZIP 写入与校验一致性 / 临时文件清理 / 超旧 64 MB 与 16 MB 限制 / 损坏与非法路径检测、文件名规范化与格式化、vCard 折行 / 转义 / 分组与去重、JSON 转义 / 深度 / 重复键、归档清单与校验和篡改及损坏提示、网关权限 / 失败映射与恢复异常路径、设置编解码兼容与字体缩放取整、进程重建后的状态恢复与清理、数据模型映射与界面派生状态。
- 加密备份解锁 / 错误密码 / 篡改提示、备份内容勾选与子集导入等交互仅经 JVM 单元测试验证，未做上机 / 模拟器实测。
- 上一轮的目录 / 文件名去前缀与历史重命名 / 删除改动已补跑验证：2 项大小写后缀用例失败系测试字面量把 `.zenkitbak` 误写为 `.zenkibak`，修正测试后 61 项通过并单独提交修复。
- 界面改版、动态取色、SAF 另存、进程重建恢复等新改动未做上机 / 模拟器实测，验收步骤已整理在 [docs/device-verification-steps.md](docs/device-verification-steps.md)，上机结果回填 [docs/emulator-verification.md](docs/emulator-verification.md)；上一轮 MVP 实测见 [docs/emulator-verification.md](docs/emulator-verification.md)。
- 本轮（任务化备份、恢复预演与回滚）验证：JVM 单元测试 368 项全部通过，其中本轮新增 12 个测试类共 156 项（`BackupTaskTest` 13、`ExportCheckpointTest` 15、`ExportCheckpointStoreTest` 8、`BackupFormatPreparedEntryTest` 11、`BackupVerificationTest` 9、`RestorePlanTest` 19、`RestoreJournalTest` 15、`RestoreUndoLogTest` 10、`RestoreTaskCodecTest` 8、`AndroidBackupGatewayTaskTest` 21、`PreferencesRestoreTaskStoreTest` 6、`BackupViewModelTaskTest` 21），`:app:testDebugUnitTest`、`:app:assembleDebug` 与 `:app:ktlintCheck` 均成功。
- 任务续传、校验清单展示、恢复预演、失败项重试、回滚与全部新增界面流程仅经 JVM 单元测试验证，未做上机 / 模拟器实测（按约定本轮不开模拟器、不建 AVD），验收步骤已补充到 [docs/device-verification-steps.md](docs/device-verification-steps.md)。

### 计划
- 详情见 [TODO.md](TODO.md)。

## [0.0.1] - 2026-12-29

### 变更

- 套件统一发布：版本号统一为 `0.0.1`（`VERSION_NAME=0.0.1`，`VERSION_CODE=1`），与 ZenKit 其余 App 对齐。
- 包名 / `applicationId` 未改动，功能与代码逻辑无变更。

## [0.1.0] - 2026-12-28

首个 MVP 版本。

### 新增
- 联系人（vCard 3.0，必选）、短信、通话记录、日历事件（可选）备份，打包为带 `manifest.json` 清单与 `checksums.sha256` 校验的 `.zenkitbak`（ZIP）文件，保存至 `Documents/ZenKitBackup/`（Android 9 及以下为应用专属文档目录）。
- 导入页：系统文件选择器（SAF）与本地备份选择、导入前完整校验（逐文件 SHA-256、清单汇总 `payloadSha256`、条目数、版本与路径安全）、条目数量预览、联系人恢复与成功 / 失败汇总及失败明细。
- 权限引导页：4 步分步授权说明、已尝试状态记录、系统不再弹窗时引导前往系统设置。
- 备份历史列表：名称、时间、大小、条目数、分类明细与清单校验值；点击进入导入。
- 设置页：主题模式（跟随系统 / 浅色 / 深色）、默认备份项（同步到备份页勾选）、权限与存储说明、隐私与版本信息。
- 浅色 / 深色主题与多处动效（首页脉冲卡片、导出进度条、按钮按压反馈、页面与结果过渡、刷新旋转、空状态漂浮光点）。
- 自绘占位应用图标（ZenKit 图标包暂无 `backup` 资产），Canvas 自绘界面图标。
- 纯本地离线：不申请 `INTERNET` 权限与存储权限。
- JVM 单元测试：领域层编解码与归档校验、数据层网关与设置编解码、ViewModel 状态流转。
- 工程文档：README（含备份格式与开源借鉴说明）、CHANGELOG、TODO、Apache-2.0 LICENSE。

### 修复
- 首页横幅由固定高度改为最小高度 152dp 并随内容自适应，避免底部「纯本地 · 无网络权限」标签被裁切（模拟器实测发现）。

### 验证
- 在 API 36 模拟器上完成测试联系人 / 短信的导出 → 校验 → 预览 → 恢复 → 清理全流程，详见 [docs/emulator-verification.md](docs/emulator-verification.md)。
