# Deadliner for Windows

Deadliner，一款简洁高效的 Deadline 记录管理软件。这是它的 Windows 原生客户端，用 Compose Multiplatform Desktop（Kotlin）开发，界面和功能以 [Deadliner-macOS](https://github.com/DeadlinerStudio/Deadliner-macOS) 为参考，与手机端共用 [DeadlinerCore](https://github.com/DeadlinerStudio/DeadlinerCore)：数据库、同步和业务规则来自 Core。

> **技术预览（0.1.0）**：已能在 Windows 上安装并打开。输入法、托盘、通知、缩放，以及与其他设备的真实同步还在验证。请先不要连接正在使用的 WebDAV 数据。

### 相关项目

- [**DeadlinerCore**](https://github.com/DeadlinerStudio/DeadlinerCore)：Deadliner 跨平台核心（Kotlin Multiplatform）
- [**Deadliner-macOS**](https://github.com/DeadlinerStudio/Deadliner-macOS)：基于 SwiftUI 的 **macOS** 客户端
- [**Deadliner-Client**](https://github.com/DeadlinerStudio/Deadliner-Client)：基于 Electron + React 的桌面客户端
- [**Deadliner**](https://github.com/DeadlinerStudio/Deadliner)：**Android** 客户端
- [**Deadliner-iOS**](https://github.com/DeadlinerStudio/Deadliner-iOS)：**iOS** 客户端
- [**DeadlinerNEXT**](https://github.com/DeadlinerStudio/DeadlinerNEXT)：**原生鸿蒙**客户端

## 功能

- **今天、任务、习惯、灵感、概览、专注、归档**：与 Mac 版相同的页面结构
- **快速添加与分享链接**：支持子任务、分类、星标和备注
- **WebDAV 同步与备份**：与手机端、Mac 端使用同一种文件
- **Lifi AI**：对话助手、一句话识别任务和习惯、月度洞察
- **系统集成**：托盘面板、通知、Windows 凭据管理器、浅色 / 深色、中文 / 英文

Mac 版 2026 年 12 月 22 日的更新尚未移植。

## 截图

<img src="./assets/today-light.png" alt="今天" width="100%" />
<img src="./assets/tasks-light.png" alt="任务" width="100%" />
<img src="./assets/habits-dark.png" alt="习惯（深色）" width="100%" />

截图由测试在 macOS 上用示例数据离屏生成，字体与 Windows 上不同。

## 下载

目前不提供安装包。

## 从源码构建

需要 JDK 21、Python 3 和 [GitHub CLI](https://cli.github.com/)。开发可以在 macOS 或 Windows 上进行，目前主要在 macOS 上测试。

**Core 包是组织的私有包**（其中含闭源的 Lifi），账号需要有它的读取权限，所以组织以外的人暂时无法直接构建。

```bash
gh auth refresh -h github.com -s read:packages
python3 scripts/core_package.py cli-windows .deadliner-core/cli-windows --lock core-package.lock.json  # 下载并校验 core-package.lock.json 锁定的 Core
./gradlew run
./gradlew test
```

在 macOS 上运行时，数据放在 `~/Library/Application Support/Deadliner-Windows-Dev`；Windows 上放在 `%LOCALAPPDATA%\Deadliner`。可以用环境变量 `DEADLINER_DATA_DIR` 指定别的目录。

### 打包

```bash
# 便携 ZIP，需要一份解压好的 Windows x64 JDK 21
./gradlew packagePortableWindows -Pdeadliner.windowsJdk=<JDK 目录>
# 由 ZIP 生成单文件 exe，需要 MinGW-w64
python3 scripts/package_exe.py
```

打包产物含闭源 Lifi，只能在自己的电脑上使用，**不要上传或分发**。

### 测试

测试使用临时目录和替身，不连接真实的 WebDAV 或 AI 服务。界面测试离屏渲染，部分会与 `reference/` 里 Mac 版生成的参考图比较，依赖 macOS 字体，因此请在 macOS 上运行完整测试。`scripts/parity/` 用相同的输入核对 Windows 与 Mac 的日期、排序、习惯和提醒规则。

## 贡献

欢迎提交 Issue 或 Pull Request。请不要在 Issue 里附上真实任务数据、密码或 API Key。

## 许可证

本项目基于 GNU 宽通用公共许可证（LGPL）2.1 版发布，或（由你选择）任何更高版本（`LGPL-2.1-or-later`），详情请参见 [LICENSE](LICENSE)。界面和行为移植自同样许可的 Deadliner-macOS。

DeadlinerCore 使用 MIT 许可证，Lifi 为闭源组件，不包含在本仓库中。字体、图标等第三方内容的许可见 [THIRD-PARTY-NOTICES.txt](packaging/resources/common/licenses/THIRD-PARTY-NOTICES.txt)。
