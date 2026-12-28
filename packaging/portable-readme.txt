Deadliner for Windows {version}：Windows 10 / 11 x64 便携包

运行时：Java {java_version}，{module_count} 个模块（含区域数据、辅助功能桥接和 Windows 证书库支持）
Core：{core_version}
本包包含闭源 Lifi，仅供所有者在自己的电脑上使用，不要转发或上传。

一、解压
- 用 U 盘或局域网共享拷过来最省事。如果 ZIP 是从浏览器、邮件或聊天软件下载的，先在 ZIP 所在文件夹打开 PowerShell 运行
    Unblock-File .\Deadliner-Windows-{version}-x64.zip
  再解压，否则 Windows 会对解压出的文件逐个提示安全警告。
- 完整解压到只含英文字母、数字、连字符和点的路径，例如 C:\Deadliner\。解压后得到 Deadliner-Windows-{version}-x64 文件夹
  （里面有 Deadliner.cmd），下文的「包目录」都指这个文件夹，命令都在这里运行。
  路径里有中文时，系统的「非 Unicode 程序的语言」须能表示这些字符（中文系统可以）。验证「用户名含中文」时单独测，
  并记下 Get-WinSystemLocale 的结果。

二、用临时数据试跑（建议先这样）
在包目录打开 PowerShell，运行：
    $env:DEADLINER_DATA_DIR = "$env:TEMP\Deadliner-Trial-Data"
    .\Deadliner.cmd
数据、设置和诊断日志都放在这个目录，不碰正式数据目录。应用只为这个目录登记通知所需的注册表项，不建开始菜单快捷方式；
这个目录或包目录删除后，下次启动应用会自动清掉这些登记。
环境变量只在当前 PowerShell 窗口有效：在别处双击 Deadliner.cmd 会使用正式数据目录。

三、正式使用
双击 Deadliner.cmd（会闪一下命令行窗口）。数据在 %LOCALAPPDATA%\Deadliner\。应用每次启动时为当前 Windows 用户登记通知身份，
并在开始菜单建「Deadliner for Windows」快捷方式；移动包目录后重新启动一次即可更新。

四、清除登记
删除包目录之前，在包目录的 PowerShell 里运行下面任一命令，删除应用为当前 Windows 用户登记的开始菜单快捷方式、通知身份、
COM 激活项和尚未弹出的提醒（不动数据、设置和保存的密码）：
    powershell -ExecutionPolicy Bypass -File .\register-shortcut.ps1 -Remove
  （另外清掉通知中心里已经显示的通知）
    .\runtime\bin\java.exe '@launch.args' --unregister
  （执行完才返回，并打印删除了几个身份；.\Deadliner.cmd --unregister 也能清除，但会立刻返回、不显示结果）
保存的 WebDAV 和 AI 服务密码在「控制面板 → 凭据管理器 → Windows 凭据」里，名称以 com.deadliner.windows 开头；
试用数据目录的密码名称以 com.deadliner.windows.preview. 开头。不再需要时在那里删除。

五、启动不了时
- 先确认 Deadliner 没在运行（托盘里退出，或在任务管理器结束 javaw.exe；否则下面的命令只会唤起已运行的那份，什么也不打印）。
  然后在包目录的 PowerShell 里运行下面三行，日志会同时打印在窗口里（第一行让中文不乱码，第二行让日志也输出到窗口）：
    chcp 65001
    $env:DEADLINER_LOG_CONSOLE = "1"
    .\runtime\bin\java.exe '@launch.args'
- 日志文件：运行中的诊断日志在数据目录的 Diagnostics\deadliner-diagnostics.log（正式数据在 %LOCALAPPDATA%\Deadliner\Diagnostics\）。
  数据目录或日志本身打不开时，原因写进 %TEMP%\Deadliner-startup-error.log。
- 「Windows 安全中心 → 应用和浏览器控制 → 智能应用控制」开着时，可能拦下未签名的原生库，表现为启动失败或读不了数据：
  包里的 app\native\skiko-windows-x64.dll、运行时解压到数据目录 native\ 下的 sqlite-*-sqlitejdbc.dll、
  以及解压到 %TEMP% 下、文件名以 jna 开头的 .dll。请记下提示内容。


Deadliner for Windows {version}, portable package for Windows 10/11 x64 (Java {java_version}, {module_count} modules, Core {core_version}).
Contains the closed-source Lifi component: for the owner's own computers only. Extract the whole ZIP to a path made only of ASCII letters,
digits, hyphens and dots, such as C:\Deadliner\ (run Unblock-File on the ZIP first if it was downloaded); run every command in PowerShell inside the extracted
Deadliner-Windows-{version}-x64 folder. To try it with throwaway data, run $env:DEADLINER_DATA_DIR = "$env:TEMP\Deadliner-Trial-Data"
followed by .\Deadliner.cmd. Otherwise double-click Deadliner.cmd; data lives in %LOCALAPPDATA%\Deadliner. Before deleting the folder, run
powershell -ExecutionPolicy Bypass -File .\register-shortcut.ps1 -Remove (or .\runtime\bin\java.exe '@launch.args' --unregister) to remove
the Start menu shortcut, notification identities and pending reminders; saved passwords stay in Credential Manager under names starting
with com.deadliner.windows. If the app does not start, make sure no copy is still running (quit it from the tray), then run chcp 65001, then $env:DEADLINER_LOG_CONSOLE = "1", then
.\runtime\bin\java.exe '@launch.args' to see the log in the window. The log file is Diagnostics\deadliner-diagnostics.log in the data
folder; failures to open the data folder or the log itself go to %TEMP%\Deadliner-startup-error.log.
