"""Prepare a shareable task and collect its reply without a model connection."""

import argparse
import json
from pathlib import Path
from uuid import UUID, uuid4


REPLY_INSTRUCTIONS = (
    "请完成 text 中的任务。将结果保存为 UTF-8 JSON 文件，"
    "文件只含 request_id 和 answer 两个字段。原样复制 request_id，answer 填写结果字符串。"
)


def read_object(path: Path) -> dict:
    with path.open(encoding="utf-8-sig") as file:
        payload = json.load(file)
    if not isinstance(payload, dict):
        raise ValueError(f"{path.name} 必须包含一个 JSON 对象。")
    return payload


def publish(path: Path, content: bytes) -> Path:
    try:
        file = path.open("xb")
    except FileExistsError:
        if path.read_bytes() == content:
            return path
        raise ValueError(f"{path.name} 已存在且内容不同，请指定另一个输出目录。") from None
    try:
        with file:
            file.write(content)
    except (OSError, KeyboardInterrupt):
        path.unlink(missing_ok=True)
        raise
    return path


def prepare(source: Path, output_dir: Path) -> Path:
    text = source.read_text(encoding="utf-8-sig")
    if not text.strip():
        raise ValueError("任务正文不能为空。")
    request_id = str(uuid4())
    payload = {"request_id": request_id, "text": text, "reply_instructions": REPLY_INSTRUCTIONS}
    content = json.dumps(payload, ensure_ascii=False, indent=2) + "\n"
    return publish(output_dir / f"handoff-request-{request_id}.json", content.encode("utf-8"))


def complete(request_file: Path, reply_file: Path, output_dir: Path) -> Path:
    request = read_object(request_file)
    request_id = request.get("request_id")
    if not isinstance(request_id, str) or not isinstance(request.get("text"), str):
        raise ValueError("请提供 prepare 生成的任务文件。")
    try:
        request_uuid = UUID(request_id)
    except ValueError:
        raise ValueError("任务文件的 request_id 格式无效。") from None
    if str(request_uuid) != request_id:
        raise ValueError("任务编号必须与 prepare 生成的编号一致。")

    reply = read_object(reply_file)
    if reply.keys() != {"request_id", "answer"}:
        raise ValueError("回复文件只应包含 request_id 和 answer 两个字段。")
    if reply["request_id"] != request_id:
        raise ValueError("回复中的 request_id 与任务文件不一致。")
    answer = reply["answer"]
    if not isinstance(answer, str) or not answer.strip():
        raise ValueError("回复中的 answer 必须是非空文本。")
    return publish(output_dir / f"handoff-result-{request_id}.txt", answer.encode("utf-8"))


def main() -> None:
    parser = argparse.ArgumentParser(description="准备可手动共享的任务并在本机收回结果。")
    actions = parser.add_subparsers(dest="action", required=True)

    create = actions.add_parser("prepare", help="从 UTF-8 文本生成任务 JSON")
    create.add_argument("source", type=Path, help="包含任务要求和可共享材料的文本文件")
    create.add_argument("--shareable", required=True, action="store_true", help="确认正文可交给辅助 AI")
    create.add_argument("--out-dir", type=Path, default=Path.cwd(), help="已存在的输出目录")

    collect = actions.add_parser("complete", help="核对任务编号并导出回复正文")
    collect.add_argument("request", type=Path, help="prepare 生成的任务 JSON")
    collect.add_argument("reply", type=Path, help="辅助 AI 返回的回复 JSON")
    collect.add_argument("--out-dir", type=Path, default=Path.cwd(), help="已存在的输出目录")

    args = parser.parse_args()
    try:
        if not args.out_dir.is_dir():
            raise ValueError("输出目录必须已存在。")
        if args.action == "prepare":
            destination = prepare(args.source, args.out_dir)
        else:
            destination = complete(args.request, args.reply, args.out_dir)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    print(destination.resolve())


if __name__ == "__main__":
    main()
