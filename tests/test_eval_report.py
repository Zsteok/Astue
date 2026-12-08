import json
from pathlib import Path

from evals import eval_local


CASES = Path(__file__).resolve().parents[1] / "evals" / "zh-eval-cases.json"


def test_reports_keep_attempt_metadata_without_prompts_or_answers(monkeypatch, tmp_path):
    token = "test-eval-token"
    sent = []

    def send(client, method, target, payload, timeout):
        if target == "/health":
            return 200, b'{"status":"ok"}'
        assert method == "POST" and target == "/tasks"
        assert payload["mode"] == "local" and payload["allow_cloud"] is False
        sent.append(payload["request_id"])
        if len(sent) == 2:
            raise eval_local.TransportError("synthetic timeout")
        if len(sent) > 2:
            return 504, b"{}"
        return 200, json.dumps({"request_id": sent[-1], "route": "local", "answer": "咨询",
                                "model": "test:" + token, "input_tokens": 42, "output_tokens": 0}).encode()

    monkeypatch.setattr(eval_local.LocalClient, "_send", send)
    monkeypatch.setenv("AF_API_TOKEN", token)
    local_path = tmp_path / "local-report.json"
    assert eval_local.main(["--cases", str(CASES), "--report", str(local_path)]) == 1
    local_text = local_path.read_text(encoding="utf-8")
    local_report = json.loads(local_text)
    assert local_report["mode"] == "local"
    rows = local_report["results"]
    assert len(rows) == len(sent) == len(set(sent)) == 20
    assert rows[0] == {"case_id": "c01", "case_type": "classification", "verdict": "pass",
                       "request_id": sent[0], "http_status": 200, "route": "local", "model": "test:******",
                       "elapsed_ms": rows[0]["elapsed_ms"], "input_tokens": 42, "output_tokens": 0}
    assert all(row["elapsed_ms"] >= 0 for row in rows)
    assert rows[1]["http_status"] is None and rows[1]["verdict"] == "fail"
    assert rows[2]["http_status"] == 504 and rows[2]["input_tokens"] is None
    assert all(value not in local_text for value in (token, "咨询", '"prompt"', '"answer"'))

    answers = tmp_path / "answers.json"
    answers.write_text(json.dumps({item["id"]: "咨询" for item in eval_local.load_cases(str(CASES))}), encoding="utf-8")
    offline_path = tmp_path / "offline-report.json"
    args = ["--cases", str(CASES), "--answers", str(answers), "--report", str(offline_path)]
    assert eval_local.main(args) == 1
    offline_report = json.loads(offline_path.read_text(encoding="utf-8"))
    assert offline_report["mode"] == "offline"
    assert offline_report["case_set_sha256"] == local_report["case_set_sha256"]
    assert offline_report["results"][0]["verdict"] == "pass"
    assert offline_report["results"][-1]["verdict"] == "manual"
    assert len(sent) == 20
    for row in offline_report["results"]:
        assert all(row[key] is None for key in (
            "request_id", "http_status", "route", "model", "elapsed_ms", "input_tokens", "output_tokens"
        ))
