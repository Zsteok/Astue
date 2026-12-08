#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地评测脚本：把 zh-eval-cases.json 里的样例串行发给本机服务并逐条判定。

用途
    python eval_local.py --cases zh-eval-cases.json [--base-url http://127.0.0.1:8000]
    python eval_local.py --cases zh-eval-cases.json --export-prompts
    python eval_local.py --cases zh-eval-cases.json --answers zh-eval-answers.json
    python eval_local.py --cases zh-eval-cases.json --report zh-eval-report-local.json

导出仅包含样例编号和题目。离线答案为以样例编号作键、回答字符串作值的 JSON 对象。
导出和离线判分无需令牌，不发送 HTTP 请求。

接口约定（与交付说明一致）
    1. GET  /health  必须返回 200 与 {"status": "ok"}，否则直接结束本轮（退出码 2）。
    2. POST /tasks   每条样例一个请求，请求体为
       {"request_id": "<新 UUID>", "mode": "local", "text": "<样例提示词>", "allow_cloud": false}
       请求头带 Authorization: Bearer <AF_API_TOKEN>，单请求超时 105 秒，只发一次。
    3. 成功响应须包含 request_id、route、answer；request_id 必须与本次发送的一致，
       route 必须为 "local"，answer 必须是非空字符串。
    4. 退出码：0 没有失败项（人工项仍需复核）；1 存在失败项；2 输入或运行环境无效。

安全约束
    - 只连 127.0.0.1，端口取自 --base-url；其它主机名直接拒绝，不会发起连接。
    - 使用 http.client，不读取 http_proxy / https_proxy 等环境变量，因此天然不走代理。
    - 不跟随重定向：3xx 一律记为失败（健康检查遇到 3xx 则直接结束）。
    - 仅访问命令显式指定的文件；HTTP 模式从 AF_API_TOKEN 环境变量读取令牌。
    - 令牌只出现在 Authorization 请求头；输出、日志、错误信息中的令牌一律替换为 ******。

仅使用 Python 3.12 标准库（同样兼容 3.11）。
"""

from __future__ import annotations

import argparse
import hashlib
import http.client
import json
import os
import re
import socket
import sys
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

# ---------------------------------------------------------------- 常量

DEFAULT_BASE_URL = "http://127.0.0.1:8000"
ALLOWED_HOST = "127.0.0.1"
TOKEN_ENV = "AF_API_TOKEN"
REQUEST_TIMEOUT = 105.0        # 交付约定：每个任务请求 105 秒
HEALTH_TIMEOUT = 30.0          # 通用默认值（约定未规定，取 30 秒）
MAX_RESPONSE_BYTES = 1_048_576  # 通用默认值：响应体上限 1 MiB
EXPECTED_CASE_COUNT = 20
PROMPT_MAX_BYTES = 2400
MASK = "******"

EXIT_OK = 0
EXIT_FAILED = 1
EXIT_SETUP = 2

TYPE_LABELS = {
    "summary": "摘要",
    "rewrite": "改写",
    "classification": "分类",
    "extraction": "信息提取",
    "format": "格式约束",
}
CASE_REQUIRED_FIELDS = ("id", "type", "prompt", "judging", "pass_criteria")
JSON_FIELD_TYPES = ("string", "integer", "number", "boolean", "array", "object", "null")
CHECK_KINDS = (
    "exact_line_count",
    "line_count_range",
    "line_regex_each",
    "line_regex_indexed",
    "startswith",
    "endswith",
    "total_chars_max",
    "max_line_chars",
    "forbid_substrings",
    "regex_fullmatch",
    "json_object",
)

# ---------------------------------------------------------------- 错误类型


class SetupError(Exception):
    """启动阶段的可预期问题：参数、样例文件、令牌、健康检查。"""


class TransportError(Exception):
    """单个请求的传输层问题（已转成中文描述，不含请求头）。"""


# ---------------------------------------------------------------- 输出与脱敏


class Printer:
    """统一输出，确保任何地方都不会打印出令牌。"""

    def __init__(self, token: str = "") -> None:
        self._token = token
        if hasattr(sys.stdout, "reconfigure"):
            try:  # 避免 Windows 控制台因编码问题直接抛 UnicodeEncodeError
                sys.stdout.reconfigure(encoding="utf-8", errors="replace")
            except (ValueError, OSError):  # pragma: no cover - 平台差异
                pass

    def scrub(self, text: str) -> str:
        if self._token:
            text = text.replace(self._token, MASK)
            text = text.replace("Bearer " + self._token, "Bearer " + MASK)
        return text

    def out(self, text: str = "") -> None:
        sys.stdout.write(self.scrub(text) + "\n")
        sys.stdout.flush()

    def err(self, text: str) -> None:
        sys.stderr.write(self.scrub(text) + "\n")
        sys.stderr.flush()


def preview(text: str, limit: int = 320) -> str:
    """把回答压成便于阅读的片段，换行后续行保持缩进。"""
    body = text
    suffix = ""
    if len(body) > limit:
        body = body[:limit]
        suffix = f"…（原回答共 {len(text)} 个字符，已截断）"
    body = body.replace("\r\n", "\n").replace("\r", "\n")
    return body.replace("\n", "\n" + " " * 10) + suffix


def describe_chars(text: str) -> str:
    return f"{len(text)} 个字符"


# ---------------------------------------------------------------- 样例文件校验


def read_cases_file(path: str) -> Any:
    if not path:
        raise SetupError("--cases 不能为空")
    if not os.path.exists(path):
        raise SetupError(f"样例文件不存在：{path}")
    if os.path.isdir(path):
        raise SetupError(f"--cases 指向的是目录而不是文件：{path}")
    try:
        with open(path, "r", encoding="utf-8-sig") as handle:
            return json.load(handle)
    except UnicodeDecodeError:
        raise SetupError("样例文件必须是 UTF-8 编码")
    except json.JSONDecodeError as exc:
        raise SetupError(f"样例文件不是合法 JSON：第 {exc.lineno} 行第 {exc.colno} 列附近 {exc.msg}")
    except OSError as exc:
        raise SetupError(f"读取样例文件失败：{exc.strerror or exc}")


def validate_patterns(problems: List[str], where: str, value: Any, key: str) -> None:
    if not isinstance(value, str) or not value:
        problems.append(f"{where} 的 {key} 必须是非空字符串正则")
        return
    try:
        re.compile(value)
    except re.error as exc:
        problems.append(f"{where} 的 {key} 不是合法正则（{exc}）")


def validate_check(problems: List[str], where: str, check: Any) -> None:
    if not isinstance(check, dict):
        problems.append(f"{where} 的 check 必须是对象")
        return
    kind = check.get("kind")
    if kind not in CHECK_KINDS:
        problems.append(f"{where} 出现未知检查类型 {kind!r}")
        return
    if kind in ("exact_line_count", "total_chars_max", "max_line_chars"):
        if not isinstance(check.get("value"), int) or check.get("value") < 1:
            problems.append(f"{where} 的 {kind}.value 必须是正整数")
    elif kind == "line_count_range":
        low, high = check.get("min"), check.get("max")
        if not isinstance(low, int) or not isinstance(high, int) or low < 1 or high < low:
            problems.append(f"{where} 的 line_count_range 需要满足 1 <= min <= max 的整数")
    elif kind == "line_regex_each":
        validate_patterns(problems, where, check.get("pattern"), "pattern")
    elif kind == "line_regex_indexed":
        patterns = check.get("patterns")
        if not isinstance(patterns, list) or not patterns:
            problems.append(f"{where} 的 line_regex_indexed.patterns 必须是非空数组")
        else:
            for idx, pattern in enumerate(patterns, 1):
                validate_patterns(problems, f"{where} 第 {idx} 个", pattern, "pattern")
    elif kind == "regex_fullmatch":
        validate_patterns(problems, where, check.get("pattern"), "pattern")
    elif kind in ("startswith", "endswith"):
        if not isinstance(check.get("value"), str) or check.get("value") == "":
            problems.append(f"{where} 的 {kind}.value 必须是非空字符串")
    elif kind == "forbid_substrings":
        values = check.get("values")
        if not isinstance(values, list) or not values or not all(isinstance(v, str) and v for v in values):
            problems.append(f"{where} 的 forbid_substrings.values 必须是非空字符串数组")
    elif kind == "json_object":
        order = check.get("key_order")
        values = check.get("values")
        if not isinstance(order, list) or not order or not all(isinstance(k, str) and k for k in order):
            problems.append(f"{where} 的 json_object.key_order 必须是非空字符串数组")
        elif len(set(order)) != len(order):
            problems.append(f"{where} 的 json_object.key_order 有重复键")
        if not isinstance(values, dict):
            problems.append(f"{where} 的 json_object.values 必须是对象")
        elif isinstance(order, list) and set(values) != set(order):
            problems.append(f"{where} 的 json_object.values 键集合必须与 key_order 一致")


def validate_judging(problems: List[str], where: str, judging: Any) -> None:
    if not isinstance(judging, dict):
        problems.append(f"{where} 的 judging 必须是对象")
        return
    mode = judging.get("mode")
    if mode not in ("auto", "manual"):
        problems.append(f"{where} 的 judging.mode 必须是 auto 或 manual")
        return
    if mode == "manual":
        for key in ("must_keep", "fail_if"):
            value = judging.get(key)
            if not isinstance(value, list) or not value or not all(isinstance(v, str) and v.strip() for v in value):
                problems.append(f"{where} 的人工复核项 {key} 必须是非空字符串数组")
        limits = judging.get("limits")
        if limits is not None and not isinstance(limits, dict):
            problems.append(f"{where} 的 judging.limits 必须是对象")
        return

    method = judging.get("method")
    if method == "label_exact":
        labels = judging.get("allowed_labels")
        expected = judging.get("expected")
        if not isinstance(labels, list) or len(labels) < 2 or not all(isinstance(v, str) and v for v in labels):
            problems.append(f"{where} 的 allowed_labels 必须是至少两个非空字符串")
        elif len(set(labels)) != len(labels):
            problems.append(f"{where} 的 allowed_labels 有重复标签")
        elif expected not in labels:
            problems.append(f"{where} 的 expected 必须取自 allowed_labels")
    elif method == "json_fields":
        fields = judging.get("fields")
        if not isinstance(fields, list) or not fields:
            problems.append(f"{where} 的 fields 必须是非空数组")
        else:
            seen = set()
            for idx, item in enumerate(fields, 1):
                if not isinstance(item, dict):
                    problems.append(f"{where} 第 {idx} 个字段必须是对象")
                    continue
                key = item.get("key")
                if not isinstance(key, str) or not key:
                    problems.append(f"{where} 第 {idx} 个字段缺少 key")
                elif key in seen:
                    problems.append(f"{where} 字段 key 重复：{key}")
                else:
                    seen.add(key)
                if item.get("type") not in JSON_FIELD_TYPES:
                    problems.append(f"{where} 第 {idx} 个字段的 type 不在支持范围内")
                if "value" not in item:
                    problems.append(f"{where} 第 {idx} 个字段缺少预期 value")
            for key in ("allow_extra_keys", "allow_code_fence"):
                if key in judging and not isinstance(judging[key], bool):
                    problems.append(f"{where} 的 {key} 必须是布尔值")
    elif method == "format_checks":
        checks = judging.get("checks")
        if not isinstance(checks, list) or not checks:
            problems.append(f"{where} 的 checks 必须是非空数组")
        else:
            for idx, check in enumerate(checks, 1):
                validate_check(problems, f"{where} 第 {idx} 项检查", check)
    else:
        problems.append(f"{where} 的 judging.method 无法识别：{method!r}")


def validate_case(problems: List[str], index: int, case: Any, seen_ids: set) -> None:
    where = f"第 {index} 条"
    if not isinstance(case, dict):
        problems.append(f"{where} 必须是对象")
        return
    for key in CASE_REQUIRED_FIELDS:
        if key not in case:
            problems.append(f"{where} 缺少必需字段 {key}")
    case_id = case.get("id")
    if not isinstance(case_id, str) or not case_id.strip():
        problems.append(f"{where} 的 id 必须是非空字符串")
    else:
        where = f"编号 {case_id}"
        if case_id in seen_ids:
            problems.append(f"{where} 的编号重复")
        seen_ids.add(case_id)
    case_type = case.get("type")
    if case_type not in TYPE_LABELS:
        problems.append(f"{where} 的 type 必须是 {'/'.join(TYPE_LABELS)} 之一")
    prompt = case.get("prompt")
    if not isinstance(prompt, str) or not prompt.strip():
        problems.append(f"{where} 的 prompt 必须是非空字符串")
    else:
        size = len(prompt.encode("utf-8"))
        if size > PROMPT_MAX_BYTES:
            problems.append(f"{where} 的 prompt 有 {size} 字节，超过 {PROMPT_MAX_BYTES} 字节上限")
    criteria = case.get("pass_criteria")
    if not isinstance(criteria, str) or not criteria.strip():
        problems.append(f"{where} 的 pass_criteria 必须是非空字符串")
    if "judging" in case:
        validate_judging(problems, where, case["judging"])


def load_cases(path: str) -> List[Dict[str, Any]]:
    data = read_cases_file(path)
    if isinstance(data, dict):
        if "cases" not in data:
            raise SetupError("样例文件缺少顶层字段 cases")
        cases = data["cases"]
    elif isinstance(data, list):
        cases = data
    else:
        raise SetupError("样例文件顶层必须是对象或数组")
    if not isinstance(cases, list):
        raise SetupError("cases 必须是数组")

    problems: List[str] = []
    if len(cases) != EXPECTED_CASE_COUNT:
        problems.append(f"样例条数必须为 {EXPECTED_CASE_COUNT}，当前为 {len(cases)}")
    seen_ids: set = set()
    for index, case in enumerate(cases, 1):
        validate_case(problems, index, case, seen_ids)
    if problems:
        raise SetupError("样例文件校验未通过：\n" + "\n".join("  - " + item for item in problems))
    return cases


def load_answers(path: str, cases: Sequence[Dict[str, Any]]) -> Dict[str, str]:
    try:
        answers = read_cases_file(path)
    except SetupError as exc:
        raise SetupError(f"读取答案失败：{exc}") from None
    if not isinstance(answers, dict):
        raise SetupError("答案文件必须是以样例编号作键、回答字符串作值的 JSON 对象。")
    ids = {case["id"] for case in cases}
    missing = sorted(ids - answers.keys())
    extra = sorted(answers.keys() - ids)
    invalid = sorted(case_id for case_id in ids & answers.keys()
                     if not isinstance(answers[case_id], str) or not answers[case_id].strip())
    problems = []
    for label, items in (("缺少编号", missing), ("未知编号", extra), ("空白或非文本回答", invalid)):
        if items:
            problems.append(f"{label}：{'、'.join(items)}")
    if problems:
        raise SetupError("答案文件校验未通过：" + "；".join(problems))
    return answers


# ---------------------------------------------------------------- 地址与 HTTP


def parse_base_url(raw: str) -> Tuple[str, int]:
    from urllib.parse import urlsplit

    text = (raw or "").strip()
    if not text:
        raise SetupError("--base-url 不能为空")
    if "://" not in text:
        text = "http://" + text
    try:
        parts = urlsplit(text)
        port = parts.port
    except ValueError as exc:
        raise SetupError(f"--base-url 解析失败：{exc}")
    if parts.scheme != "http":
        raise SetupError("只支持 http:// 协议，且主机必须是 127.0.0.1")
    if parts.username or parts.password:
        raise SetupError("--base-url 中不允许携带账号或密码")
    host = parts.hostname or ""
    if host != ALLOWED_HOST:
        raise SetupError(f"只允许连接 {ALLOWED_HOST}，--base-url 中的主机是 {host or '空'!r}")
    if parts.path not in ("", "/") or parts.query or parts.fragment:
        raise SetupError("--base-url 只能包含协议、主机和端口，不支持路径、查询参数或片段")
    return host, port or 80


class LocalClient:
    """只连回环地址的最小 HTTP 客户端：不读代理变量、不跟随重定向。"""

    def __init__(self, host: str, port: int, token: str, printer: Printer) -> None:
        self.host = host
        self.port = port
        self.token = token
        self.printer = printer

    def _send(self, method: str, target: str, payload: Optional[dict], timeout: float) -> Tuple[int, bytes]:
        body = None
        headers = {"Accept": "application/json", "User-Agent": "eval-local/1.0"}
        if payload is not None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        conn = http.client.HTTPConnection(self.host, self.port, timeout=timeout)
        try:
            conn.request(method, target, body=body, headers=headers)
            response = conn.getresponse()
            status = response.status
            raw = response.read(MAX_RESPONSE_BYTES + 1)
        except (TimeoutError, socket.timeout):
            raise TransportError(f"请求超时（{timeout:.0f} 秒内没有返回）")
        except ConnectionRefusedError:
            raise TransportError("连接被拒绝，目标端口没有服务在监听")
        except http.client.HTTPException as exc:
            raise TransportError(f"HTTP 协议错误（{type(exc).__name__}）")
        except OSError as exc:
            raise TransportError(f"网络错误（{exc.strerror or type(exc).__name__}）")
        finally:
            try:
                conn.close()
            except Exception:  # pragma: no cover - 关闭失败不影响判定
                pass
        if len(raw) > MAX_RESPONSE_BYTES:
            raise TransportError(f"响应体超过 {MAX_RESPONSE_BYTES} 字节上限")
        return status, raw

    def health(self) -> None:
        status, raw = self._send("GET", "/health", None, HEALTH_TIMEOUT)
        if 300 <= status < 400:
            raise SetupError("健康检查返回重定向，按约定不跟随重定向，本轮结束")
        if status != 200:
            raise SetupError(f"健康检查失败：HTTP {status}")
        try:
            data = json.loads(raw.decode("utf-8", "replace"))
        except json.JSONDecodeError:
            raise SetupError("健康检查失败：/health 返回的不是 JSON")
        if not isinstance(data, dict) or data.get("status") != "ok":
            raise SetupError('健康检查失败：响应不是 {"status": "ok"}')

    def post_task(self, payload: dict) -> Tuple[int, bytes]:
        return self._send("POST", "/tasks", payload, REQUEST_TIMEOUT)


# ---------------------------------------------------------------- 判定


def strip_fence(text: str) -> str:
    body = text.strip()
    if body.startswith("```"):
        body = re.sub(r"^```[A-Za-z0-9_-]*[ \t]*\r?\n?", "", body, count=1)
        body = re.sub(r"\r?\n?```$", "", body, count=1)
    return body.strip()


def normalize_label(text: str) -> str:
    body = text.strip().strip(" \t\r\n\"'“”‘’「」『』《》。，、,.;；！!？?：:（()）[]【】")
    return re.sub(r"\s+", "", body)


def type_matches(value: Any, type_name: str) -> bool:
    if type_name == "string":
        return isinstance(value, str)
    if type_name == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if type_name == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if type_name == "boolean":
        return isinstance(value, bool)
    if type_name == "array":
        return isinstance(value, list)
    if type_name == "object":
        return isinstance(value, dict)
    if type_name == "null":
        return value is None
    return False


def values_equal(got: Any, want: Any) -> bool:
    if isinstance(want, bool) or isinstance(got, bool):
        return isinstance(want, bool) and isinstance(got, bool) and got == want
    if isinstance(want, (int, float)) and isinstance(got, (int, float)):
        return abs(float(got) - float(want)) <= 1e-9
    if isinstance(want, list) and isinstance(got, list):
        return len(want) == len(got) and all(values_equal(g, w) for g, w in zip(got, want))
    if isinstance(want, str) and isinstance(got, str):
        return got.strip() == want.strip()
    return got == want


def judge_label(judging: dict, answer: str) -> Tuple[str, str]:
    expected = normalize_label(judging["expected"])
    got = normalize_label(answer)
    if not got:
        return "fail", "自动判定失败：回答去掉空白后为空。"
    if got == expected:
        return "pass", f"自动判定通过：归一化后的回答「{got}」与唯一正确标签一致。"
    return "fail", f"自动判定失败：归一化后的回答「{got}」与唯一正确标签「{expected}」不一致。"


def judge_json_fields(judging: dict, answer: str) -> Tuple[str, str]:
    body = strip_fence(answer) if judging.get("allow_code_fence", True) else answer.strip()
    try:
        data = json.loads(body)
    except json.JSONDecodeError as exc:
        return "fail", f"自动判定失败：回答不是合法 JSON（{exc.msg}，位置 {exc.pos}）。"
    if not isinstance(data, dict):
        return "fail", "自动判定失败：回答不是 JSON 对象。"
    problems: List[str] = []
    expected_keys = [item["key"] for item in judging["fields"]]
    for key in expected_keys:
        if key not in data:
            problems.append(f"缺少键「{key}」")
    if not judging.get("allow_extra_keys", False):
        for key in data:
            if key not in expected_keys:
                problems.append(f"出现多余键「{key}」")
    for item in judging["fields"]:
        key = item["key"]
        if key not in data:
            continue
        value = data[key]
        if not type_matches(value, item["type"]):
            problems.append(f"「{key}」类型应为 {item['type']}，实际是 {type(value).__name__}")
            continue
        if not values_equal(value, item["value"]):
            problems.append(f"「{key}」取值应为 {json.dumps(item['value'], ensure_ascii=False)}，实际是 {json.dumps(value, ensure_ascii=False)}")
    if problems:
        return "fail", "自动判定失败：" + "；".join(problems) + "。"
    return "pass", f"自动判定通过：JSON 解析成功，{len(expected_keys)} 个键的类型与取值全部符合预期。"


def split_lines(text: str) -> List[str]:
    body = text.replace("\r\n", "\n").replace("\r", "\n")
    return body.split("\n")


def run_check(check: dict, lines: List[str], normalized: str) -> Optional[str]:
    """返回 None 表示该检查通过，否则返回一条中文问题描述。"""
    kind = check["kind"]
    if kind == "exact_line_count":
        if len(lines) != check["value"]:
            return f"行数应为 {check['value']}，实际 {len(lines)}"
    elif kind == "line_count_range":
        if not (check["min"] <= len(lines) <= check["max"]):
            return f"行数应在 {check['min']}–{check['max']} 之间，实际 {len(lines)}"
    elif kind == "line_regex_each":
        pattern = re.compile(check["pattern"])
        for index, line in enumerate(lines, 1):
            if not pattern.fullmatch(line):
                return f"第 {index} 行「{line[:40]}」不符合 {check['pattern']}"
    elif kind == "line_regex_indexed":
        patterns = check["patterns"]
        if len(lines) != len(patterns):
            return f"行数应为 {len(patterns)}（按行编号逐行校验），实际 {len(lines)}"
        for index, (pattern, line) in enumerate(zip(patterns, lines), 1):
            if not re.compile(pattern).fullmatch(line):
                return f"第 {index} 行「{line[:40]}」不符合 {pattern}"
    elif kind == "startswith":
        if not normalized.startswith(check["value"]):
            return f"开头应为「{check['value']}」"
    elif kind == "endswith":
        if not normalized.endswith(check["value"]):
            return f"结尾应为「{check['value']}」"
    elif kind == "total_chars_max":
        counted = len(normalized.replace("\n", ""))
        if counted > check["value"]:
            return f"整段去掉换行后为 {counted} 个字符，超过上限 {check['value']}"
    elif kind == "max_line_chars":
        for index, line in enumerate(lines, 1):
            if len(line) > check["value"]:
                return f"第 {index} 行有 {len(line)} 个字符，超过上限 {check['value']}"
    elif kind == "forbid_substrings":
        hits = [word for word in check["values"] if word in normalized]
        if hits:
            return "出现禁止词：" + "、".join(f"「{word}」" for word in hits)
    elif kind == "regex_fullmatch":
        if not re.fullmatch(check["pattern"], normalized, flags=re.S):
            return f"整段不符合 {check['pattern']}"
    elif kind == "json_object":
        try:
            data = json.loads(normalized)
        except json.JSONDecodeError as exc:
            return f"回答不是合法 JSON（{exc.msg}）"
        if not isinstance(data, dict):
            return "回答不是 JSON 对象"
        order = check["key_order"]
        if list(data.keys()) != order:
            return f"键的顺序应为 {'、'.join(order)}，实际是 {'、'.join(data.keys())}"
        wrong = []
        for key, want in check["values"].items():
            got = data.get(key)
            if not values_equal(got, want):
                wrong.append(f"「{key}」应为 {json.dumps(want, ensure_ascii=False)}，实际 {json.dumps(got, ensure_ascii=False)}")
        if wrong:
            return "；".join(wrong)
    else:  # 校验阶段已拦截，这里只是兜底
        return f"未知检查类型 {kind}"
    return None


def judge_format(judging: dict, answer: str) -> Tuple[str, str]:
    body = strip_fence(answer) if judging.get("allow_code_fence", False) else answer
    normalized = body.strip()
    lines = split_lines(normalized)
    if normalized == "":
        lines = []
    checks = judging["checks"]
    for index, check in enumerate(checks, 1):
        problem = run_check(check, lines, normalized)
        if problem:
            return "fail", f"自动判定失败：第 {index} 项检查（{check['kind']}）未通过——{problem}。"
    return "pass", f"自动判定通过：{len(checks)} 项格式检查全部满足。"


def judge_auto(judging: dict, answer: str) -> Tuple[str, str]:
    method = judging["method"]
    if method == "label_exact":
        return judge_label(judging, answer)
    if method == "json_fields":
        return judge_json_fields(judging, answer)
    if method == "format_checks":
        return judge_format(judging, answer)
    raise SetupError(f"未知判定方式：{method!r}")


# ---------------------------------------------------------------- 单条执行


@dataclass
class CaseResult:
    case_id: str
    case_type: str
    request_id: str = ""
    verdict: str = "fail"          # pass / fail / manual
    detail: str = ""
    answer: Optional[str] = None
    elapsed: Optional[float] = None
    http_status: Optional[int] = None
    route: Optional[str] = None
    model: Optional[str] = None
    input_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    judging: dict = field(default_factory=dict)


def score_answer(result: CaseResult, answer: str) -> CaseResult:
    result.answer = answer
    if result.judging["mode"] == "manual":
        result.verdict = "manual"
        result.detail = "待人工复核：请按样例的复核标准核对回答。"
    else:
        result.verdict, result.detail = judge_auto(result.judging, answer)
    return result


def reported_tokens(value: Any) -> Optional[int]:
    return value if type(value) is int and value >= 0 else None


def run_case(client: LocalClient, case: dict) -> CaseResult:
    request_id = str(uuid.uuid4())
    result = CaseResult(case_id=case["id"], case_type=case["type"], request_id=request_id, judging=case["judging"])
    payload = {
        "request_id": request_id,
        "mode": "local",
        "text": case["prompt"],
        "allow_cloud": False,
    }
    started = time.perf_counter()
    try:
        status, raw = client.post_task(payload)
    except TransportError as exc:
        result.detail = f"请求失败：{exc}"
        return result
    finally:
        result.elapsed = time.perf_counter() - started
    result.http_status = status

    if 300 <= status < 400:
        result.detail = f"请求失败：服务返回 HTTP {status} 重定向，按约定不跟随重定向。"
        return result
    if status != 200:
        result.detail = f"请求失败：HTTP {status}（约定只接受 200）。"
        return result

    text = raw.decode("utf-8", "replace")
    try:
        data = json.loads(text)
    except json.JSONDecodeError as exc:
        result.detail = f"请求失败：响应不是合法 JSON（{exc.msg}）。"
        return result
    if not isinstance(data, dict):
        result.detail = "请求失败：响应不是 JSON 对象。"
        return result

    answer = data.get("answer")
    if isinstance(answer, str):
        result.answer = answer

    problems: List[str] = []
    returned_id = data.get("request_id")
    if returned_id != request_id:
        problems.append(f"request_id 不一致（期望 {request_id}，返回 {returned_id!r}）")
    if data.get("route") != "local":
        problems.append(f"route 应为 \"local\"，实际为 {data.get('route')!r}")
    if not isinstance(answer, str) or not answer.strip():
        problems.append("answer 不是非空字符串")
    if problems:
        result.detail = "请求失败：" + "；".join(problems) + "。"
        return result

    result.route = data["route"]
    model = data.get("model")
    if isinstance(model, str) and model.strip():
        result.model = model.strip()
    result.input_tokens = reported_tokens(data.get("input_tokens"))
    result.output_tokens = reported_tokens(data.get("output_tokens"))
    return score_answer(result, answer)


# ---------------------------------------------------------------- 汇报

VERDICT_LABELS = {"pass": "通过", "fail": "失败", "manual": "待人工复核"}


def print_case(printer: Printer, index: int, total: int, case: dict, result: CaseResult) -> None:
    type_label = TYPE_LABELS.get(result.case_type, result.case_type)
    title = case.get("title") or ""
    printer.out("")
    printer.out(f"[{index:02d}/{total}] 编号：{result.case_id}" + (f"（{title}）" if title else ""))
    request_details = (f"　请求UUID：{result.request_id}　耗时：{result.elapsed:.3f} 秒"
                       if result.request_id else "")
    printer.out(f"        类型：{type_label}{request_details}")
    if result.answer is not None:
        printer.out(f"        回答：{preview(result.answer)}")
    else:
        printer.out("        回答：（无可用回答）")

    judging = case["judging"]
    if result.verdict == "manual" and judging["mode"] == "manual":
        printer.out("        判定：待人工复核")
        printer.out("        判定依据：语义正确性由人工复核。")
        printer.out("        复核标准——必须保留：")
        for item in judging.get("must_keep", []):
            printer.out(f"          · {item}")
        printer.out("        复核标准——出现即判失败：")
        for item in judging.get("fail_if", []):
            printer.out(f"          · {item}")
        limits = judging.get("limits") or {}
        if limits:
            parts = []
            if "max_chars" in limits:
                parts.append(f"不超过 {limits['max_chars']} 个字符")
            if "max_lines" in limits:
                parts.append(f"恰好 {limits['max_lines']} 行")
            if parts:
                printer.out("        附加限制：" + "；".join(parts))
        if case.get("pass_criteria"):
            printer.out(f"        通过标准：{case['pass_criteria']}")
        return

    printer.out(f"        判定：{VERDICT_LABELS[result.verdict]}")
    printer.out(f"        判定依据：{result.detail}")
    if case.get("pass_criteria") and result.verdict != "pass":
        printer.out(f"        通过标准：{case['pass_criteria']}")


def summarize(printer: Printer, results: Sequence[CaseResult]) -> int:
    passed = sum(1 for item in results if item.verdict == "pass")
    failed = sum(1 for item in results if item.verdict == "fail")
    manual = sum(1 for item in results if item.verdict == "manual")
    printer.out("")
    printer.out("=" * 60)
    printer.out(f"汇总：通过 {passed} 条，失败 {failed} 条，待人工复核 {manual} 条（共 {len(results)} 条）")
    if manual:
        ids = "、".join(item.case_id for item in results if item.verdict == "manual")
        printer.out(f"待人工复核条目：{ids}")
    if failed:
        ids = "、".join(item.case_id for item in results if item.verdict == "fail")
        printer.out(f"失败条目：{ids}")
        printer.out("结论：存在失败项，退出码 1。")
        return EXIT_FAILED
    printer.out("结论：没有失败项，退出码 0。" + ("（待人工复核条目需人工确认）" if manual else ""))
    return EXIT_OK


def finish_run(printer: Printer, cases: Sequence[dict], results: Sequence[CaseResult],
               report_path: Optional[Path], mode: str) -> int:
    exit_code = summarize(printer, results)
    if report_path is None:
        return exit_code

    case_data = json.dumps(cases, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    report = {
        "mode": mode,
        "case_set_sha256": hashlib.sha256(case_data.encode("utf-8")).hexdigest(),
        "results": [
            {
                "case_id": printer.scrub(item.case_id),
                "case_type": item.case_type,
                "verdict": item.verdict,
                "request_id": item.request_id or None,
                "http_status": item.http_status,
                "route": item.route,
                "model": printer.scrub(item.model) if item.model else None,
                "elapsed_ms": round(item.elapsed * 1000, 3) if item.elapsed is not None else None,
                "input_tokens": item.input_tokens,
                "output_tokens": item.output_tokens,
            }
            for item in results
        ],
    }
    try:
        with report_path.open("x", encoding="utf-8", newline="\n") as file:
            file.write(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    except OSError as exc:
        printer.err(f"保存报告失败，退出码 2。{exc}")
        return EXIT_SETUP
    printer.out(f"评测报告已保存到 {report_path}")
    return exit_code


# ---------------------------------------------------------------- 入口


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="eval_local.py",
        description="导出中文评测题目、离线判分，或通过本机接口运行评测。",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="退出码：0 没有失败项；1 存在失败项；2 输入或运行环境无效。",
    )
    parser.add_argument("--cases", required=True, help="样例文件路径，例如 zh-eval-cases.json")
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL, help=f"服务地址，默认 {DEFAULT_BASE_URL}，只允许 127.0.0.1")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--export-prompts", action="store_true", help="仅把样例编号和题目以 JSON 写到标准输出")
    modes.add_argument("--answers", help="读取答案 JSON 并在本机离线判分")
    parser.add_argument("--report", type=Path, help="将结果指标保存到新的 UTF-8 JSON 文件")
    return parser


def run_offline(args: argparse.Namespace) -> int:
    printer = Printer()
    try:
        cases = load_cases(args.cases)
        if args.export_prompts:
            prompts = [{"id": case["id"], "prompt": case["prompt"]} for case in cases]
            printer.out(json.dumps(prompts, ensure_ascii=False, indent=2))
            return EXIT_OK
        answers = load_answers(args.answers, cases)
    except SetupError as exc:
        printer.err(str(exc))
        return EXIT_SETUP

    results = []
    for index, case in enumerate(cases, 1):
        result = CaseResult(case["id"], case["type"], judging=case["judging"])
        score_answer(result, answers[case["id"]])
        print_case(printer, index, len(cases), case, result)
        results.append(result)
    return finish_run(printer, cases, results, args.report, "offline")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.report is not None:
        if args.export_prompts:
            parser.error("--report 仅适用于本机接口评测或 --answers。")
        if args.report.exists() or not args.report.parent.is_dir():
            parser.error("--report 的输出目录必须存在，文件必须为新文件。")
    if args.export_prompts or args.answers is not None:
        return run_offline(args)
    token = os.environ.get(TOKEN_ENV, "").strip()
    printer = Printer(token)

    printer.out("本地评测 eval_local.py")
    printer.out(f"样例文件：{args.cases}")
    printer.out(f"服务地址：{args.base_url}")

    host = port = 0
    try:
        host, port = parse_base_url(args.base_url)
    except SetupError as exc:
        printer.out("")
        printer.out(f"启动失败：{exc}")
        printer.out("退出码 2。")
        return EXIT_SETUP

    if not token:
        printer.out("")
        printer.out(f"启动失败：环境变量 {TOKEN_ENV} 未设置或为空。")
        printer.out(f"请先在本机设置 {TOKEN_ENV}（PowerShell 示例：$env:{TOKEN_ENV}=\"你的令牌\"）。")
        printer.out("退出码 2。")
        return EXIT_SETUP
    printer.out(f"令牌：已从环境变量 {TOKEN_ENV} 读取（输出中一律显示为 {MASK}）")

    try:
        cases = load_cases(args.cases)
    except SetupError as exc:
        printer.out("")
        printer.out(str(exc))
        printer.out("退出码 2。")
        return EXIT_SETUP
    printer.out(f"样例校验：通过，共 {len(cases)} 条，提示词均不超过 {PROMPT_MAX_BYTES} 字节")

    client = LocalClient(host, port, token, printer)
    try:
        client.health()
    except SetupError as exc:
        printer.out("")
        printer.out(str(exc))
        printer.out("健康检查未通过，本轮不发送任何样例。退出码 2。")
        return EXIT_SETUP
    except TransportError as exc:
        printer.out("")
        printer.out(f"健康检查失败：{exc}。本轮不发送任何样例。退出码 2。")
        return EXIT_SETUP
    printer.out(f"健康检查：通过（GET /health 返回 200 且 status=ok，超时 {HEALTH_TIMEOUT:.0f} 秒）")
    printer.out(f"开始串行发送 {len(cases)} 条样例，单请求超时 {REQUEST_TIMEOUT:.0f} 秒，每条只发送一次。")

    results: List[CaseResult] = []
    for index, case in enumerate(cases, 1):
        result = run_case(client, case)
        print_case(printer, index, len(cases), case, result)
        results.append(result)

    return finish_run(printer, cases, results, args.report, "local")


if __name__ == "__main__":
    sys.exit(main())
