# Agent Foundry 启动包

将 AgentFoundry 目录解压至卷标为 AF_PORTABLE 的外置 USB SSD。配套手册建议放在 SSD 的 Docs 目录。Python、Git、Ollama、WSL2 和 Docker 需要在各主机另行安装。

1. 安装 Python 3.12 和 Git，重新打开 PowerShell。
2. 在项目根目录阅读并运行 `scripts\bootstrap.ps1`。它会在本机 Local AppData 建环境并跑测试。
3. 按手册第 06 节设置 `AF_DB` 与随机 `AF_API_TOKEN`，启动原生 FastAPI。
4. 从另一终端先发 mock 请求，再按需启用 Windows Ollama 或显式授权 OpenAI API。

首次建环境时，脚本会先通过 Windows Python 启动器查找 3.12，再查找已由 uv 安装的 3.12。也可以用 `-PythonExecutable` 传入 Python 3.12 的绝对路径。

服务使用 POST /tasks，提交 request_id（UUID）、text、mode（mock/local/cloud）和 allow_cloud。重复已受理 ID 返回 409。SQLite 只记录运行元信息，任务结果由响应返回。

提交超时或收到 409 时，用相同的 Bearer 令牌向 `GET /tasks/{request_id}` 查询原编号。它返回受理时间、路由、状态和已记录的 Token 用量。`started` 表示已受理但尚无完成记录，`ok` 表示已完成，`unknown` 表示供应商结果不确定。`404` 表示当前账本查不到该编号。状态查询不会触发模型调用，任务正文和回答不在账本里。

- AF_LOCAL_ENABLED=1 启用 Windows 原生 Ollama。AF_LOCAL_MODEL 默认 qwen3:4b。
- AF_API_TOKEN 或 AF_API_TOKEN_FILE 用于鉴权，至少 32 字符。
- OPENAI_API_KEY 或 OPENAI_API_KEY_FILE 用于云端，云模型快照固定在源码中。
- AF_DAILY_CALLS 和 AF_MONTHLY_CALLS 默认每账本 25 / 750 次，按 UTC。失败与未知亦计入。
- 用 `python -m foundry.backup NEW_FILE.sqlite3` 生成一致性快照，目标必须不存在。
- Compose 只在宿主回环发布。AF_SECRET_DIR 指向源码和 SSD 之外的 bearer 与 openai 文件。mock 时 openai 文件可为空。

包内无真实凭据。Windows 和 Linux 的完整操作、换机、备份和预算步骤见[便携部署手册](docs/Agent-Foundry-Playbook.zh-CN.html)。

## 手动任务交接

把任务要求和可以共享的材料写入一份 UTF-8 文本。以下示例在项目根目录运行，任务文件和结果保存到上一级目录。

```powershell
$py = Join-Path $env:LOCALAPPDATA 'AgentFoundry\venv312\Scripts\python.exe'
$request = & $py -m foundry.handoff prepare ..\task-input.txt --shareable --out-dir ..
# 把 $request 指向的文件交给辅助 AI，然后把它返回的 JSON 保存为 handoff-reply.json。
& $py -m foundry.handoff complete $request ..\handoff-reply.json --out-dir ..
```

交给辅助 AI 的文件只包含任务编号、文本和回复格式。`--shareable` 表示已确认整段文本可共享。辅助 AI 回传 `request_id` 和 `answer`，本机核对编号后导出 `handoff-result-<编号>.txt`。结果正文仍需按任务要求复核。两条命令均在本机读写文件，无需启动 FastAPI 或设置令牌。

## 中文验收

`evals/` 包含 20 道虚构题目、离线判分脚本和 6 道补充复测题。先用 `--export-prompts` 导出供答题方使用的题目，再用 `--answers` 在本机评估返回的答案 JSON。摘要和改写题仍需按评分要点复核。

```powershell
& $py .\evals\eval_local.py --cases .\evals\zh-eval-cases.json --export-prompts
& $py .\evals\eval_local.py --cases .\evals\zh-eval-cases.json --answers ..\zh-eval-answers.json --report ..\zh-eval-report-offline.json
# 本机服务已启用 local 路由，并已设置 AF_API_TOKEN 后运行。
& $py .\evals\eval_local.py --cases .\evals\zh-eval-cases.json --report ..\zh-eval-report-local.json
```

`--report` 可选，输出目录须已存在，并使用新文件名。报告记录题集 SHA-256、逐题判定、请求编号、HTTP 状态、路由、本机模型标识、客户端耗时和 Token 用量。缺失的指标用 `null` 表示，离线判分只填写题目和判定字段。报告只含指标，便于复核时与题目及原始答卷对应。

## 许可证

[MIT License](LICENSE)
