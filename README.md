# 备份换机

Android 本地备份与换机工具，包名 `com.zenkit.backup`，全简体中文界面，完全离线运行，不申请 `INTERNET` 权限。

## 主要功能

- 备份：联系人（vCard 3.0，始终必选）、短信、通话记录、日历事件（可选），打包为带清单与 SHA-256 校验的 `.zenkitbak` 文件
- 完整性校验：归档内含 `manifest.json` 清单与 `checksums.sha256` 校验文件，导入时逐文件重新校验
- 导入：通过系统文件选择器或最近备份选择文件，校验并预览数据数量后恢复联系人，展示新增 / 跳过 / 失败汇总；本机已存在的联系人会自动跳过，避免重复写入
- 备份历史：列出已保存的备份，显示名称、时间、大小、条目数与校验值，点击可进入导入；支持重命名与删除（均有确认提示，删除仅移除本机备份文件）
- 权限引导：分步说明各权限用途，系统不再弹窗时引导前往系统设置
- 设置：主题（跟随系统 / 浅色 / 深色）、默认备份项、权限与存储说明

## 系统要求

- Android 8.0（API 26）及以上，目标 API 36

## 安装与构建

- 需要 JDK 17+ 与 Android SDK。
- 依赖本地共享库 zenkit-common，构建前需先将其发布到本地 Maven 仓库或按项目配置传入其路径。
- 构建安装包：`./gradlew :app:assembleDebug`，产物为 `app/build/outputs/apk/debug/app-debug.apk`。
- 运行单元测试：`./gradlew :app:testDebugUnitTest`。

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

`.zenkitbak` 是标准 ZIP 容器，包含 `manifest.json` 清单、`checksums.sha256` 校验文件，以及按所选类型生成的 `contacts.vcf`、`sms.json`、`call_logs.json`、`calendar.json`。导入时会校验文件格式、版本、大小上限、路径安全与逐文件 SHA-256，失败时给出中文原因。

## 已知限制

- 仅恢复联系人；短信、通话记录与日历事件当前只导出、不写回系统。
- 联系人恢复按规范化姓名与号码判断重复，已存在的条目跳过而不合并或覆盖，不做字段级更新。
- 单个备份文件上限 64 MB（单条目 16 MB）。
- Android 8–9 上备份保存到应用专属外部文档目录，卸载应用会一并删除。

## 许可证

Apache License 2.0，见 [LICENSE](LICENSE)。
