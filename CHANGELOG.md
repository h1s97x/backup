# 更新日志

本项目的所有重要变更都会记录在此文件，格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [未发布]

### 变更
- 界面按 ZenKit v2（ColorOS 风格）标准升级：补全语义色与分层容器色板（浅色 / 深色）、卡片 24dp / 行 20dp / 标签 12dp / 胶囊 999dp 圆角、系统栏透明与冷启动窗口底色（`values` / `values-night` 资源）；统一按压回弹弹簧、触感反馈与点击热区（`tappable`），列表与卡片错峰入场（`staggeredAppear`），标签切换按方向滑动淡入，导入 / 历史 / 权限页内容切换统一淡入放大过渡，底部导航改为悬浮圆角胶囊。
- 首页、导入、历史、设置与权限引导页补齐骨架屏加载态（导入校验、历史读取）、流光进度条、数字滚动统计与恢复结果三联统计；固定高度按钮与分段控件随系统字体缩放适度增高（上限 1.5 倍）。
- 联系人恢复新增去重：按规范化姓名与号码判断，本机已存在及本批次已恢复的联系人会跳过而不重复写入（号码重合即视为同一联系人；姓名仅在至少一侧无号码时参与比较），只跳过不合并、不覆盖；`RestoreSummary` 新增 `skipped`，恢复提示与导入结果卡片展示新增 / 跳过 / 失败三项统计。
- 备份历史支持重命名与删除：历史卡片新增「重命名」「删除」操作与二次确认对话框；重命名自动清洗非法字符并补全 `.zenkitbak` 后缀，重名或无效输入给出明确提示；删除仅移除本机备份文件，不影响系统里的原始数据；MediaStore 与旧版目录文件均支持。
- 用户可见的备份目录与文件名去掉 ZenKit 前缀：新备份写入 `Documents/Backup/`、文件名前缀 `Backup_`；旧版 `Documents/ZenKitBackup/` 目录与 `ZenKitBackup_*.zenkitbak` 文件继续被列出并可正常读取恢复。
- 启动图标接入 ZenKit v2 图标包 `backup` 正式资产（胡桃棕 #96663C，圆润云朵剪影 + 向上箭头镂空）：432×432 自适应前景 / 背景 PNG（`mipmap-xxxhdpi`）、五档密度 `ic_launcher.png` / `ic_launcher_round.png` 兜底与 `mipmap-anydpi-v26` 自适应配置，移除原有占位矢量 drawable；设置页「应用图标」说明同步更新；图标包未提供 monochrome 单色层，未接入 API 33+ 主题图标。

### 验证
- 上一轮已验证：JVM 单元测试 56 项全部通过（新增 `ContactDedupeTest` 10 项、`UiMetricsTest` 4 项，并补充恢复去重的 ViewModel 与网关用例），`:app:assembleDebug` 构建成功。
- 本轮新增的目录/文件名去前缀与历史重命名/删除改动在收尾时按要求中止了构建与单测，尚未完成验证（最近一次运行编译通过，61 项单测中 2 项大小写后缀用例失败，已改用小写比较修复但未复跑），下轮需重新执行 `:app:testDebugUnitTest :app:assembleDebug`。
- 界面改版本轮未做上机 / 模拟器实测，视觉与动效验收留待统一安排；上一轮 MVP 实测见 [docs/emulator-verification.md](docs/emulator-verification.md)。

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
