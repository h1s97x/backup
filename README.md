# 备份换机

Android 本地备份与换机工具，包名 `com.zenkit.backup`，全简体中文界面，完全离线运行，不申请 `INTERNET` 权限。

## 主要功能

- 备份：联系人（vCard 3.0）、短信、通话记录、日历事件均可按需勾选（至少保留一项），只打包所选类别；支持设置密码导出加密备份（AES-256-CTR 加密 + HMAC-SHA256 完整性校验，密码经 PBKDF2WithHmacSHA256 派生），打包为带清单与 SHA-256 校验的 `.zenkitbak` 文件；备份完成卡片可通过系统文件选择器「另存到其他位置 / SD 卡」
- 任务化备份与续传：备份以任务形式执行，首页展示阶段进度（读取联系人 / 短信 / 通话记录 / 日历 → 打包 → 保存）与各阶段已完成 / 失败 / 取消状态，可随时取消；取消或中断后保留检查点与续传暂存文件，下次以相同勾选项开始备份时自动续传（已完成的类别校验后复用，不再重复读取设备数据），勾选项变化时自动清理旧暂存文件；也可在首页主动放弃续传
- 校验信息：备份完成后生成条目清单（类型、条目数、大小、SHA-256）与整包校验值并在备份完成卡片展示；导入预览同样展示校验清单，并可在恢复前重新校验
- 完整性校验：归档内含 `manifest.json` 清单与 `checksums.sha256` 校验文件，导入时逐文件重新校验，并交叉核对校验清单与清单声明的文件、条目是否完全一致；加密备份解密后再校验，文件被篡改或截断时明确提示损坏
- 导入：通过系统文件选择器或最近备份选择文件，兼容全部类别的旧备份与任意类别子集；未加密备份直接校验并预览数据数量与联系人明细后恢复联系人；加密备份先提示输入导出密码解锁，密码错误时明确提示并可重试；可选择「跳过已存在（默认）」或「覆盖已存在」（对本机首个 RawContact 按字段合并：备份非空字段更新本机值、空白字段保留原值，号码 / 邮箱 / 地址保留已有条目并追加新条目，不删除原有数据，保留头像与分组等其它字段）；恢复过程显示进度并支持取消，结束后展示新增 / 更新 / 跳过 / 失败汇总
- 恢复预演与回滚：恢复前先生成只读预演，列出将新增 / 覆盖 / 冲突 / 跳过的联系人条目、变更字段与受影响的账户与应用，用户确认后才执行；包含覆盖或冲突时需二次确认。恢复按任务执行并展示阶段进度、可取消；结束后可只重试失败项（已完成部分不重做、不丢进度），或回滚本次恢复（删除新增联系人、还原被覆盖的字段、删除新增的号码 / 邮箱 / 地址行），回滚同样需二次确认；上次未完成的恢复任务在重新打开应用时仍会提示并可回滚
- 备份历史：列出已保存的备份，显示名称、时间、大小、条目数与校验值，点击可进入导入；每条备份可一键校验完整性（逐文件 SHA-256 与清单交叉校验，结果直接显示在卡片上；加密备份无密码时提示进入导入页输入密码校验）；支持重命名与删除（均有确认提示，删除仅移除本机备份文件）；加密备份无法直接读取明文清单，历史条目数量与校验值留空回退，不影响解锁导入
- 权限引导：分步说明各权限用途，系统不再弹窗时引导前往系统设置
- 设置：主题（跟随系统 / 浅色 / 深色）、Material You 动态取色（Android 12 及以上可选，默认关闭）、默认备份项、权限与存储说明
- 界面适配：横屏 / 折叠屏展开 / 平板等宽屏下，主内容列与底部悬浮导航限制最大宽度 600dp 并居中，避免单列控件被拉伸过宽；支持 Android 13+ 主题图标（单色层复用白色剪影前景，由系统按 alpha 着色）

## 系统要求

- Android 8.0（API 26）及以上，目标 API 36

## 安装与构建

- 需要 JDK 17+ 与 Android SDK。
- 依赖共享库 zenkit-common（JitPack 坐标 `com.github.h1s97x:common:v0.1.0`，仓库 `https://jitpack.io`，首次解析需要联网）；本地有 zenkit-common 源码时可加 `-PzenkitCommonPath=<zenkit-common 路径>` 以源码方式构建。
- 构建安装包：`./gradlew :app:assembleDebug`，产物为 `app/build/outputs/apk/debug/app-debug.apk`。
- 运行单元测试：`./gradlew :app:testDebugUnitTest`。
- 真机 / 模拟器验收项与操作步骤见 [docs/device-verification-steps.md](docs/device-verification-steps.md)。

## CI 与覆盖率

- **持续集成**：CNB 通过 `.cnb.yml` 与 `ci/android.Dockerfile`（JDK 17 + Android SDK 36）运行流水线，并挂载 `gradle:/root/.gradle:copy-on-write` 缓存：
  - 推送 `main`：`build-and-test` 运行 `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:ktlintCheck`、`:app:koverXmlReportDebug`、`:app:koverVerifyDebug`；同一推送还会由 `sync-to-github` 同步到 GitHub 同名仓库。
  - Pull Request 到 `main`：`pull-request-check` 运行同样的测试、构建、ktlint 与覆盖率检查；不引用密钥、不同步 GitHub。
- **覆盖率**：使用 Kover Gradle 插件 `0.9.11`（Apache-2.0），仅统计 `:app` debug 变体的本地 JVM 单元测试（29 个测试类 / 379 项测试），不包含 `androidTest` / 真机插桩测试；统计范围包含 Compose UI、依赖 `Context` / `MediaStore` 的实现与 `BuildConfig` 等。
- **最低门槛**：`app/build.gradle.kts` 的 Kover 验证规则要求 debug 变体行覆盖率（LINE）不低于 **33%**（`minBound(33)`），低于门槛时 `koverVerifyDebug` 失败并阻断流水线。
- **当前基线（2027-01-01）**：行 37.61%（3006 / 7992）、指令 31.12%（21925 / 70446）、分支 40.08%（1706 / 4257）、方法 54.18%（499 / 921）、类 75.50%（151 / 200）。门槛按当前行覆盖率留出约 4.6 个百分点波动余量。
- **本地执行**：

  ```bash
  # 单测、构建、ktlint 与覆盖率门槛一次跑完
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:ktlintCheck \
    :app:koverXmlReportDebug :app:koverVerifyDebug

  # 单独生成 HTML / XML 覆盖率报告（会自动运行 debug 单测）
  ./gradlew :app:koverHtmlReportDebug :app:koverXmlReportDebug
  ```

  本地首次构建如未发布 JitPack 依赖，可在命令后追加 `-PzenkitCommonPath=<zenkit-common 源码目录>`。覆盖率报告位于 `app/build/reports/kover/htmlDebug/index.html` 与 `app/build/reports/kover/reportDebug.xml`，详细基线见 [docs/ENGINEERING.md](docs/ENGINEERING.md)。

## 权限与隐私

| 权限 | 用途 |
| --- | --- |
| `READ_CONTACTS` | 备份联系人 |
| `WRITE_CONTACTS` | 恢复时写入联系人 |
| `READ_SMS` | 备份短信 |
| `READ_CALL_LOG` | 备份通话记录 |
| `READ_CALENDAR` | 备份日历事件 |

- 未声明 `INTERNET` 权限，没有任何联网代码或三方网络 SDK。
- 不声明存储权限：Android 10+ 通过 MediaStore 写入 `Documents/Backup/`，Android 8–9 写入应用专属外部文档目录；旧版本保存的 `Documents/ZenKitBackup/` 备份仍会被列出并可正常读取恢复。
- 备份文件只保存在本机，不上传任何服务器；应用关闭了系统自动备份（`allowBackup="false"`）。

## 备份文件说明

`.zenkitbak` 是标准 ZIP 容器，包含 `manifest.json` 清单、`checksums.sha256` 校验文件，以及按所选类型生成的 `contacts.vcf`、`sms.json`、`call_logs.json`、`calendar.json`（未勾选的类别不写入归档）。导出与导入校验均为流式 ZIP 处理：导出时各载荷条目先流式写入临时文件并计算大小与 SHA-256，再流式打包到目标文件；导入时逐条目流式解压到临时目录并校验，结束后清理临时文件，不把整个归档读入内存。导入时会校验文件格式、版本、安全上限、路径安全与逐文件 SHA-256，并独立交叉核对 `checksums.sha256` 与 `manifest.json`（路径集合、清单自身哈希、每个文件哈希、归档无未声明条目），失败时给出中文原因。

选择加密导出时，`.zenkitbak` 外层变为认证加密容器：首行为 `ZENKITENC1`，第二行为紧凑 JSON 头（记录格式版本、算法、PBKDF2 迭代次数 120000、16 字节随机盐、16 字节随机 nonce 与密码校验值），其后为整个 ZIP 归档的 AES-256-CTR 密文与 32 字节 HMAC-SHA256 认证标签（encrypt-then-MAC，密钥由 PBKDF2WithHmacSHA256 512 位输出拆分）。密码至少 4 位，仅在导出时使用、不保存在应用内；导入时先校验密码（错误会明确提示且可重试），再流式解密并完成同样的 ZIP 完整性与 SHA-256 校验，密文或认证标签被改动 / 截断时提示加密备份已损坏。未加密的旧 `.zenkitbak`（ZIP 文件头）会被自动识别并按原方式读取，即使携带密码也不影响兼容。

## 已知限制

- 仅恢复联系人；短信、通话记录与日历事件当前只导出、不写回系统。未勾选联系人时导出的备份可正常校验与预览，但恢复联系人按钮会提示「备份中没有联系人，无需恢复」。
- 加密备份的密码只用于本次导出与导入解锁，不保存在应用内也不会上传；忘记密码后无法恢复该备份，请妥善保管。
- 选择加密导出时整个 ZIP 归档（含清单与校验文件）都会被加密，因此历史列表无法读取加密备份的条目数量与校验值（留空显示），需要点击进入导入并输入密码后查看预览。
- 加密备份的 PBKDF2 迭代次数固定为 120000，密码强度由用户自行保证（仅校验非空且不少于 4 位）；导出与导入均为流式处理，大备份加密导入时仍需先完成密码校验再解密校验 ZIP。
- 联系人恢复按规范化姓名与号码判断重复：默认跳过已存在条目；选择「覆盖已存在」时仅对本机匹配到的首个 RawContact 按字段合并（备份空白字段保留本机原值，号码 / 邮箱 / 地址只追加未重复的新条目，其它账户下的同一联系人不受影响），未管理的头像、分组等字段保持不动。
- 任务续传、恢复预演、失败项重试与回滚目前只覆盖联系人恢复；回滚依赖应用内保存的撤销记录，清除应用数据或卸载应用后无法回滚；预演基于预演时的本机联系人快照，预演之后本机联系人发生变化时以实际写入结果为准。
- 动态取色（Material You）需要 Android 12（API 31）及以上，低版本系统上开关禁用。
- 大备份采用单文件流式 ZIP，未实现分卷；为防止压缩炸弹保留安全上限：单个条目解压后最大 1 GB、单次导入全部条目解压总量最大 4 GB、校验清单最大 4 MB。
- 导出与校验会在应用缓存 / 临时目录生成载荷临时文件，空间不足时会失败；校验通过后解码单个数据条目（如 `sms.json`）仍需按该条目明文大小占用内存。
- Android 8–9 上备份保存到应用专属外部文档目录，卸载应用会一并删除。

## 许可证

Apache License 2.0，见 [LICENSE](LICENSE)。
