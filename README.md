# 备份换机

Android 本地备份与换机工具，包名 `com.zenkit.backup`，全简体中文界面，完全离线运行，不申请 `INTERNET` 权限。

## 主要功能

- 备份：联系人（vCard 3.0，始终必选）、短信、通话记录、日历事件（可选），打包为带清单与 SHA-256 校验的 `.zenkitbak` 文件；备份完成卡片可通过系统文件选择器「另存到其他位置 / SD 卡」
- 完整性校验：归档内含 `manifest.json` 清单与 `checksums.sha256` 校验文件，导入时逐文件重新校验，并交叉核对校验清单与清单声明的文件、条目是否完全一致
- 导入：通过系统文件选择器或最近备份选择文件，校验并预览数据数量与联系人明细后恢复联系人；可选择「跳过已存在（默认）」或「覆盖已存在」（对本机首个 RawContact 按字段合并：备份非空字段更新本机值、空白字段保留原值，号码 / 邮箱 / 地址保留已有条目并追加新条目，不删除原有数据，保留头像与分组等其它字段）；恢复过程显示进度并支持取消，结束后展示新增 / 更新 / 跳过 / 失败汇总
- 备份历史：列出已保存的备份，显示名称、时间、大小、条目数与校验值，点击可进入导入；支持重命名与删除（均有确认提示，删除仅移除本机备份文件）
- 权限引导：分步说明各权限用途，系统不再弹窗时引导前往系统设置
- 设置：主题（跟随系统 / 浅色 / 深色）、Material You 动态取色（Android 12 及以上可选，默认关闭）、默认备份项、权限与存储说明

## 系统要求

- Android 8.0（API 26）及以上，目标 API 36

## 安装与构建

- 需要 JDK 17+ 与 Android SDK。
- 依赖共享库 zenkit-common（JitPack 坐标 `com.github.h1s97x:common:v0.1.0`，仓库 `https://jitpack.io`，首次解析需要联网）；本地有 zenkit-common 源码时可加 `-PzenkitCommonPath=<zenkit-common 路径>` 以源码方式构建。
- 构建安装包：`./gradlew :app:assembleDebug`，产物为 `app/build/outputs/apk/debug/app-debug.apk`。
- 运行单元测试：`./gradlew :app:testDebugUnitTest`。
- 真机 / 模拟器验收项与操作步骤见 [docs/device-verification-steps.md](docs/device-verification-steps.md)。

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

`.zenkitbak` 是标准 ZIP 容器，包含 `manifest.json` 清单、`checksums.sha256` 校验文件，以及按所选类型生成的 `contacts.vcf`、`sms.json`、`call_logs.json`、`calendar.json`。导出与导入校验均为流式 ZIP 处理：导出时各载荷条目先流式写入临时文件并计算大小与 SHA-256，再流式打包到目标文件；导入时逐条目流式解压到临时目录并校验，结束后清理临时文件，不把整个归档读入内存。导入时会校验文件格式、版本、安全上限、路径安全与逐文件 SHA-256，并独立交叉核对 `checksums.sha256` 与 `manifest.json`（路径集合、清单自身哈希、每个文件哈希、归档无未声明条目），失败时给出中文原因。

## 已知限制

- 仅恢复联系人；短信、通话记录与日历事件当前只导出、不写回系统。
- 联系人恢复按规范化姓名与号码判断重复：默认跳过已存在条目；选择「覆盖已存在」时仅对本机匹配到的首个 RawContact 按字段合并（备份空白字段保留本机原值，号码 / 邮箱 / 地址只追加未重复的新条目，其它账户下的同一联系人不受影响），未管理的头像、分组等字段保持不动。
- 动态取色（Material You）需要 Android 12（API 31）及以上，低版本系统上开关禁用。
- 大备份采用单文件流式 ZIP，未实现分卷；为防止压缩炸弹保留安全上限：单个条目解压后最大 1 GB、单次导入全部条目解压总量最大 4 GB、校验清单最大 4 MB。
- 导出与校验会在应用缓存 / 临时目录生成载荷临时文件，空间不足时会失败；校验通过后解码单个数据条目（如 `sms.json`）仍需按该条目明文大小占用内存。
- Android 8–9 上备份保存到应用专属外部文档目录，卸载应用会一并删除。

## 许可证

Apache License 2.0，见 [LICENSE](LICENSE)。
