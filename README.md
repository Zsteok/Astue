# Astue 接续工作台

Astue 是免费开源的电脑至手机接续工具。Windows 上的 Astue 工作台和 Android 客户端连接同一个桥接进程，接收同一会话的结构化消息、步骤、确认卡片和错误。Android 使用系统原生控件渲染。

**零账单起步**：离线 mock、Windows Ollama、本地 Git 阅读都无需 VPS、Docker、OpenAI API 密钥或额外服务账号。4G/5G 可通过已有私有网络连接。Codex 模式沿用电脑上合法配置的 Codex 登录或供应商用量，可能有账号额度和费用。

## 电脑起步

安装 Node.js 22+ 与 Git。在 Windows PowerShell 中进入仓库，运行：

```powershell
Set-Location 'G:\Aoutputs\AgentFoundry'
node --version
node --test bridge/bridge.test.mjs
# 在密码管理器生成至少 32 个随机 ASCII 字符。脚本将提示输入，不回显。
.\scripts\start-bridge.ps1 -Mode mock
```

如果 PowerShell 策略拦截脚本，可直接运行 `node bridge/server.mjs --mode mock`，提前在当前进程设置 `ASTUE_TOKEN`。打开 <http://127.0.0.1:8765>，输入同一个令牌。发送 `/card` 验证交互卡片，发送 `/error` 验证红色报错，两端应显示一致。演示模式不会执行模型或系统命令。

## 手机连接

1. 通过 [GitHub Actions](https://github.com/Zsteok/Astue/actions/workflows/astue-bridge.yml) 的最近一次绿色构建下载 `Astue-Android-debug`，解包安装 `app-debug.apk`。也可以在 Android Studio 打开 `android`，用 JDK 17、Gradle 8.11.1 和 Android SDK 35 执行 `gradle --project-dir android :app:assembleDebug`。仅安装来自自己构建或可信来源的 APK。
2. 电脑与手机登录同一私有网络。Tailscale Personal 可用于个人免费部署。在管理员 PowerShell 执行 `tailscale serve --bg http://127.0.0.1:8765`，完成 Tailscale 控制台的 HTTPS 设置，执行 `tailscale serve status` 抄下私有 HTTPS 地址。只给自己的设备授予访问权限。服务仅监听本机回环，无需路由器端口转发。
3. 在手机选择电脑桌面桥、填入私有 HTTPS 地址和同一个令牌。试着让电脑发送一条消息，再关闭手机 Wi‑Fi，通过 4G/5G 查看同一条回复和卡片。电脑须开机、桥接进程须运行。
4. 在手机点「后台报错」并授予通知权限，才会在离开界面后监听并提示任务报错或断线。通知使用 Android 前台服务，省电策略、系统时限、强制停止和失去网络都会影响送达。恢复网络后重新读取最新状态，桥接进程退出时内存中的演示与 Ollama 会话会清空。

网络说明：[Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve)。运行 Android 时使用真实 HTTPS 证书。HTTP 仅用于手机本机 `127.0.0.1` 的 PRoot 或本地 SSH 转发。

## 后端与设备模式

| 模式 | 适用情况 | 启动方法 |
|---|---|---|
| 电脑上的免费本地模型 | Windows 已启动 Ollama，且 `ollama pull qwen3:4b` 已完成 | `.\scripts\start-bridge.ps1 -Mode ollama`。模型由 `/api/tags` 实际返回 |
| 电脑上的 Codex 任务 | 已安装并登录 Codex CLI，用工程交互卡、改动和摘要 | `.\scripts\start-bridge.ps1 -Mode codex`。使用工作区写入和按请求批准 |
| 手机本机 PRoot | Android 上已经在 PRoot/Termux 安装 Node.js 22+，并放置该仓库 | 在手机执行 `node bridge/server.mjs --mode mock`。若手机**有可用的本地 Ollama 兼容服务**，可改用 `--mode ollama`，需实测设备规格，不随 APK 安装推理运行时 |
| SSH 转发 | 已有授权连接的 SSH 主机 | 从手机的 SSH 客户端执行 `ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8765:127.0.0.1:8765 用户@主机`，手机填 `http://127.0.0.1:8765`。只使用已经验证过的 SSH 主机密钥 |

`ollama` 模式固定本机回环、最多带入最近 10 条历史并使用 4K 上下文。默认 `mock`，选择 Ollama 不会转云。Codex 模式可以从后端提供的模型和推理档位中选择，并使用 `/compact`。Neon、Hydrogen、Carbon、Claude、GPT 是模型角色入口，对应模型只有在当前后端实际返回时才激活。Gemini 和 Claude 池尚未接入，本版只读 Codex 返回的实际窗口、用量、缓存和上下文数据。

Astue 的桌面工作台与手机对接的是同一桥接会话。可用 `-ThreadId <同工作区的本地 ID>` 恢复同工作区的 Codex 会话。已在独立 Codex 窗口运行的任务不能由另一 App Server 直接接管。共享 App Server 的 `-Transport proxy` 仅适用于有兼容本机控制套接字的环境，具体第三方客户端与现有线程接续需实测。如果想直接接续官方 Codex 应用当下正在运行的会话，可用 [OpenAI 官方 Codex 远程功能](https://developers.openai.com/blog/mastering-codex-remote-for-engineering)。Astue 本身使用 [公开 App Server 协议](https://developers.openai.com/codex/app-server/)。

## 文件与产物

- 文件列表和 `@` 补全来自指定 Git 工作区，文件读取会检查实际路径。Diff 可显示后端当前改动或本机 Git 跟踪的改动。
- 输入 `/` 查询已加载的 Skills 与已安装插件。选中的 Skill 按结构化输入提交，插件列表用于查看可用能力。
- 启动时可指定一个专用产物目录，例如 `-Artifacts G:\Aoutputs\AstueShare`（先建立目录）。只把你想给同一私有网络上的已配对手机看的产物放进去。手机客户端可保存支持的图像、文档、音视频及 APK，内置常见图片预览和带进度条的音频播放，其余类型可请求系统应用打开。
- 桥接令牌能读取共享会话和项目文件，并可批准当前任务请求。将它保存在密码管理器，分享范围限定在你控制的设备。令牌不会写入仓库或网址。选择交互卡片前先核对请求。
- 此版的文件和代码预览为文本视图。待接入功能包括双池真实供应商数据、APK 内置 PRoot/推理运行时、内置终端与定时任务、手机 AI 控制，以及全格式富媒体渲染。

## 许可证与旧版本

采用 [MIT License](LICENSE)。旧的 Agent Foundry 脚本和 [原版说明](docs/legacy-foundry.md) 仍可用于已有任务。
