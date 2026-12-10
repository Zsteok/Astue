# Astue 接续工作台

![Astue 网页工作台](docs/astue-workbench.webp)

Astue 是免费开源的电脑至手机接续工具。Windows 上的 Astue 工作台和 Android 客户端连接同一个桥接进程，接收同一会话的结构化消息、步骤、确认卡片和错误。Android 使用系统原生控件渲染。

**零账单起步**：离线 mock、Windows Ollama、本地 Git 阅读都无需 VPS、Docker、OpenAI API 密钥或额外服务账号。4G/5G 可通过已有私有网络连接。Codex 模式沿用电脑上合法配置的 Codex 登录或供应商用量，可能有账号额度和费用。

## v0.7.2 界面

Android 和手机网页采用浮动玻璃底栏。Android 可沿底栏横向拖动选中光斑，松手进入对应页面。关闭系统动画后改为直接切换。调试时可用 Gradle 参数 -PastuePreview 构建独立安装的 Astue Preview，便于在同一台手机上对比。

修改网页界面时可以用手机浏览器免安装预览。在 PowerShell 设置演示桥接令牌后，运行 `node bridge/server.mjs --mode mock --live-preview --port 8767 --root <示例工作区>`，再执行 `adb reverse tcp:8767 tcp:8767`。手机打开 `http://127.0.0.1:8767/#overview`。保存 CSS 会原位更新样式，其他网页资源改动会重新载入当前页面。这个入口使用本机回环和 USB，适合修改网页界面时快速对照。

手机或网页打开「改动」后，每隔约 1.5 秒检查共享工作区的 Git 差异。电脑保存文件后，已跟踪文件的改动和未被忽略的新建 UTF-8 文本文件会在页面内更新，差异未变时桥接只回送状态。退出页面后停止轮询。「本轮差异」仍可查看任务后端已报告的补丁。实时视图读取磁盘，未保存内容、二进制文件和超过读取限制的新文件不在此视图内。

Android 工作台更新了顶栏、底部导航、发送栏、消息卡片和确认卡。执行计划可以展开查看进度。滚动到末尾时会接收最新消息，阅读历史时会按原来的消息位置继续显示。产物页可按文件名搜索，并直接预览图片或另存原件。预览使用有大小限制的临时下载和缩小解码。

网页端有独立的对话、文件、改动、产物和定时任务视图。Android 以原生控件提供底部导航、错误状态和模型面板。玻璃层用于导航和控制区，正文和确认卡保留清晰对比。材质原则参考 [Apple Materials](https://developer.apple.com/design/human-interface-guidelines/materials)。

可点击 Astue 标志打开工作台概览。「外观」提供白天、黑夜、跟随系统，以及蜜桃花雾／薄荷云朵配色和通透／柔雾材质。「语言」提供跟随系统、简体中文、English、繁體中文、日本語、Español、Français、Deutsch。网页跟随浏览器首选语言，Android 跟随设备语言，遇到不支持的语言时回退到简体中文。设置、导航和主要操作按所选语言显示。会话内容和桥接返回的数据保留来源语言。窄屏可以收起运行面板，键盘打开时隐藏底部导航。

点击右上角的头像即可打开角色详情。五位角色是 Luna（Qwen）、Wren（Gemini）、Jade（Llama）、Ember（Claude）和 Skye（ChatGPT）。卡片下方显示 AI 名称，详情和模型下拉菜单显示英文角色名。桌面桥或本机后端报告对应模型后，点卡片即可选用，推理档位由该模型提供。同系列的其他版本用名字加编号区分，原始模型 ID 继续用于 API 请求。离线演示可以浏览五个角色。

会话上方可打开产物和导出 Markdown。输入 `/` 或 `@` 可查看带说明的命令、技能、插件和工作区文件。网页提供消息复制及系统朗读，Android 提供复制与原生保存，产物会按图片、音视频、文档与安装包和代码文本分组。
## 电脑起步

安装 Node.js 22+ 与 Git。在 Windows PowerShell 中进入仓库，运行：

```powershell
Set-Location 'G:\Aoutputs\AgentFoundry'
node --version
node --test bridge/bridge.test.mjs bridge/local.test.mjs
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
| 手机本机 PRoot | Android 上已经在 PRoot/Termux 安装 Node.js 22+，并放置该仓库 | 在手机执行 `node bridge/server.mjs --mode mock`。手机运行 llama.cpp 后可用 `--mode llama`，运行本机 Ollama 后可用 `--mode ollama`。模型和运行时单独安装，见下方 |
| SSH 转发 | 已有授权连接的 SSH 主机 | 从手机的 SSH 客户端执行 `ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8765:127.0.0.1:8765 用户@主机`，手机填 `http://127.0.0.1:8765`。只使用已经验证过的 SSH 主机密钥 |

`ollama` 模式固定本机回环、最多带入最近 10 条历史并使用 4K 上下文。默认 `mock`，选择 Ollama 不会转云。Codex 模式可以从后端提供的模型和推理档位中选择，并使用 `/compact`。Luna、Wren、Jade、Ember、Skye 对应的模型以当前后端实际返回为准。Gemini 和 Claude 池尚未接入，本版只读 Codex 返回的实际窗口、用量、缓存和上下文数据。

Astue 的桌面工作台与手机对接的是同一桥接会话。可用 `-ThreadId <同工作区的本地 ID>` 恢复同工作区的 Codex 会话。已在独立 Codex 窗口运行的任务不能由另一 App Server 直接接管。共享 App Server 的 `-Transport proxy` 仅适用于有兼容本机控制套接字的环境，具体第三方客户端与现有线程接续需实测。如果想直接接续官方 Codex 应用当下正在运行的会话，可用 [OpenAI 官方 Codex 远程功能](https://developers.openai.com/blog/mastering-codex-remote-for-engineering)。Astue 本身使用 [公开 App Server 协议](https://developers.openai.com/codex/app-server/)。

## 文件与产物

- 文件列表和 `@` 补全来自指定 Git 工作区，文件读取会检查实际路径。Diff 可显示后端当前改动或本机 Git 跟踪的改动。
- 输入 `/` 查询已加载的 Skills 与已安装插件。选中的 Skill 按结构化输入提交，插件列表用于查看可用能力。
- 启动时可指定一个专用产物目录，例如 `-Artifacts G:\Aoutputs\AstueShare`（先建立目录）。只把你想给同一私有网络上的已配对手机看的产物放进去。手机客户端可保存支持的图像、文档、音视频及 APK，内置常见图片预览和带进度条的音频播放，其余类型可请求系统应用打开。
- 桥接令牌能读取共享会话和项目文件，并可批准当前任务请求。将它保存在密码管理器，分享范围限定在你控制的设备。令牌不会写入仓库或网址。选择交互卡片前先核对请求。
- 原生界面支持常见 Markdown 和简单公式符号，复杂 TeX、部分音视频编码及 Office 内嵌渲染由系统兼容应用处理。仅 Codex 额度是自动读取的真实账号数据。Gemini 的 API 项目限额和 Claude 的组织用量服务与个人订阅窗口不同，应用中保留真实来源说明。

## 本机推理、终端、定时任务和手机动作

### 关掉电脑后在 Android 上运行模型

用 Android 上可信发行渠道的 Termux。可以在 Termux 原生环境安装工具，或在已配置的 ARM64 PRoot Linux 发行版中使用对应的 Node.js 22+ 和 llama.cpp。本项目 APK 可访问 Android 本机的回环服务。先准备与手机 RAM 匹配的 GGUF 小模型，建议从约 0.5B–1.5B 的量化版开始。依实际许可获取模型。

如果你已有 llama.cpp 的 `llama-server` 程序，启动方式如下：

```bash
llama-server --host 127.0.0.1 --port 8080 -m "$HOME/models/model.gguf" -c 2048 -t 4
```

在同一手机的另一个 Termux / PRoot 终端进入仓库并运行：

```bash
cd ~/Astue
read -r -s -p 'Astue token: ' ASTUE_TOKEN && printf '\n'
export ASTUE_TOKEN
node bridge/server.mjs --mode llama --root . --schedule "$HOME/.local/state/astue/phone-jobs.json"
```

在 Astue 选择「本机 PRoot」，输入 `http://127.0.0.1:8765`。先在飞行模式下发一条简短文本确认，不需要网络模型。跑大型 GGUF 或长上下文可能被 Android 杀掉，先降低上下文和线程以及试较小模型。桥接会从实际后端流式读取结果。手机本地模式使用独立会话。

[llama.cpp server](https://github.com/ggml-org/llama.cpp/tree/master/tools/server) · [Termux](https://github.com/termux/termux-app)

### SSH 终端

打开 App 内「SSH 终端」，输入有权管理的主机、端口和用户。先在主机控制台取得并核对 SSH **主机公钥**。Linux 例如 `cat /etc/ssh/ssh_host_ecdsa_key.pub`，Windows OpenSSH 例如 `Get-Content "$env:ProgramData\ssh\ssh_host_ecdsa_key.pub"`。粘贴公钥类型和 Base64 两段，省略注释。建议使用非管理员专用账号与 SSH 私钥，密码仅在主机已经允许密码登录时使用。客户端严格验证主机公钥，不存留账号口令。终端为轻量文本 PTY，提供 Enter、Ctrl+C 和 Tab，面向命令输出和日常操作。

### 本地定时任务

Windows 启动时使用：

```powershell
.\scripts\start-bridge.ps1 -Mode ollama -ScheduleFile "$env:LOCALAPPDATA\Astue\jobs.json"
```

桌面和 Android 的「定时」菜单可以添加一次性或重复任务。主机必须运行。任务文件在你的主机上保存提示词和计划状态，每个桥接进程用独立状态文件。关机错过的多个重复周期合并为一次。若正在执行时主机退出，任务标为未知，由你决定是否重建。为避免自动产生费用，定时功能仅限 mock、Ollama 或 llama.cpp。

### 经确认的手机动作

模型可在回答中给出 `astue-action` 围栏 JSON。Android 将它显示为提议，你明确确认才会打开系统 Wi‑Fi 设置，或弹出系统文本分享面板。支持的 JSON 为 `{"action":"wifi_settings"}` 或 `{"action":"share_text","text":"要分享的内容"}`。没有无障碍权限、自动点屏或静默发送。

## 许可证与旧版本

采用 [MIT License](LICENSE)。旧的 Agent Foundry 脚本和 [原版说明](docs/legacy-foundry.md) 仍可用于已有任务。
