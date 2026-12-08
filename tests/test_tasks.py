import json
import sqlite3
from contextlib import closing
from datetime import datetime, timezone
from uuid import uuid4

import httpx
import httpx2
import pytest
from fastapi.testclient import TestClient
from openai import AsyncOpenAI

from foundry import ledger, main
from foundry.ledger import backup, connection

TOKEN = "test-" + "0" * 32
HEADERS = {"Authorization": "Bearer " + TOKEN}


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("AF_DB", str(tmp_path / "ledger.sqlite3"))
    monkeypatch.setenv("AF_API_TOKEN", TOKEN)
    monkeypatch.setenv("AF_LOCAL_ENABLED", "0")
    monkeypatch.delenv("AF_API_TOKEN_FILE", raising=False)
    monkeypatch.delenv("OPENAI_API_KEY_FILE", raising=False)
    monkeypatch.setenv("OPENAI_API_KEY", "test-value")
    monkeypatch.setenv("AF_DAILY_CALLS", "1")
    monkeypatch.setenv("AF_MONTHLY_CALLS", "750")
    with TestClient(main.app) as client:
        yield client


def task(mode="mock", **kwargs):
    return {"request_id": str(uuid4()), "text": "示例", "mode": mode, **kwargs}


def test_mock_auth_and_dedup(client):
    body = task()
    assert client.get("/health").status_code == 200
    assert client.post("/tasks", json=body).status_code == 401
    result = client.post("/tasks", json=body, headers=HEADERS)
    assert result.json()["route"] == "mock"
    assert client.post("/tasks", json=body, headers=HEADERS).status_code == 409
    path = "/tasks/" + body["request_id"]
    assert client.get(path).status_code == 401
    status = client.get(path, headers=HEADERS)
    assert status.status_code == 200
    assert status.headers["Cache-Control"] == "no-store"
    data = status.json()
    accepted_at = datetime.fromisoformat(data.pop("accepted_at"))
    assert accepted_at.utcoffset().total_seconds() == 0
    assert data == {"request_id": body["request_id"], "route": "mock", "status": "ok",
                    "input_tokens": None, "output_tokens": None}


def test_task_status_before_the_ledger_is_created(client, tmp_path):
    path = "/tasks/" + str(uuid4())
    assert client.get(path).status_code == 401
    response = client.get(path, headers=HEADERS)
    assert response.status_code == 404
    assert response.headers["Cache-Control"] == "no-store"
    assert not (tmp_path / "ledger.sqlite3").exists()


def test_task_status_reads_existing_ledger_with_special_chars_in_path(client, monkeypatch, tmp_path):
    path = tmp_path / "old ledger #1" / "ledger.sqlite3"
    monkeypatch.setenv("AF_DB", str(path))
    request_id = str(uuid4())
    ledger.claim(path, request_id, "mock", daily=0, monthly=0)
    result = client.get("/tasks/" + request_id, headers=HEADERS)
    assert result.status_code == 200 and result.json()["status"] == "started"


def test_cloud_requires_consent(client):
    assert client.post("/tasks", json=task("cloud"), headers=HEADERS).status_code == 403


def test_local_disable(client):
    assert client.post("/tasks", json=task("local"), headers=HEADERS).status_code == 503


def test_local_returns_model_and_usage_reported_by_ollama(client, monkeypatch):
    monkeypatch.setenv("AF_LOCAL_ENABLED", "1")
    monkeypatch.setenv("AF_LOCAL_MODEL", "configured:tag")
    async_client = httpx.AsyncClient

    def provider(request):
        assert request.url == "http://127.0.0.1:11434/api/generate"
        assert json.loads(request.content)["model"] == "configured:tag"
        return httpx.Response(200, json={"response": "回答", "model": "served:tag",
                                         "prompt_eval_count": 10, "eval_count": 0})

    monkeypatch.setattr(main.httpx, "AsyncClient", lambda **kwargs: async_client(
        transport=httpx.MockTransport(provider), **kwargs
    ))
    response = client.post("/tasks", json=task("local"), headers=HEADERS)
    assert response.status_code == 200
    data = response.json()
    assert data["model"] == "served:tag"
    assert (data["input_tokens"], data["output_tokens"]) == (10, 0)


def test_local_error_never_calls_cloud(client, monkeypatch):
    monkeypatch.setenv("AF_LOCAL_ENABLED", "1")

    async def unavailable(text):
        raise httpx.ConnectError("test")

    async def forbidden(text, key):
        pytest.fail("Cloud fallback occurred")

    monkeypatch.setattr(main, "local", unavailable)
    monkeypatch.setattr(main, "cloud", forbidden)
    assert client.post("/tasks", json=task("local", allow_cloud=True),
                       headers=HEADERS).status_code == 502


def test_cloud_daily_quota_and_backup(client, monkeypatch, tmp_path):
    async def fake(text, key):
        return "回答", 10, 20

    monkeypatch.setattr(main, "cloud", fake)
    original = task("cloud", allow_cloud=True)
    assert client.post("/tasks", json=original,
                       headers=HEADERS).json()["output_tokens"] == 20
    status = client.get("/tasks/" + original["request_id"], headers=HEADERS).json()
    assert (status["status"], status["input_tokens"], status["output_tokens"]) == ("ok", 10, 20)
    assert client.post("/tasks", json=task("cloud", allow_cloud=True),
                       headers=HEADERS).status_code == 429
    target = tmp_path / "backup.sqlite3"
    backup(tmp_path / "ledger.sqlite3", target)
    with closing(connection(target)) as db:
        assert db.execute("SELECT output_tokens FROM calls").fetchall() == [(20,)]


def test_failed_backup_leaves_destination_available_for_retry(tmp_path):
    source = tmp_path / "source.sqlite3"
    destination = tmp_path / "snapshot.sqlite3"
    source.write_bytes(b"not a SQLite database")

    with pytest.raises(sqlite3.DatabaseError):
        backup(source, destination)
    assert not destination.exists()

    source.unlink()
    ledger.claim(source, str(uuid4()), "mock", daily=0, monthly=0)
    backup(source, destination)
    with closing(connection(destination)) as db:
        assert db.execute("SELECT route FROM calls").fetchall() == [("mock",)]
    snapshot = destination.read_bytes()
    with pytest.raises(FileExistsError):
        backup(source, destination)
    assert destination.read_bytes() == snapshot


def test_cloud_monthly_quota_counts_previous_days(client, monkeypatch, tmp_path):
    class FixedClock:
        @staticmethod
        def now(tz):
            return datetime(2026, 1, 2, tzinfo=timezone.utc).astimezone(tz)

    async def unexpected(text, key):
        pytest.fail("Provider must not be called after the monthly quota is exhausted")

    monkeypatch.setattr(ledger, "datetime", FixedClock)
    monkeypatch.setattr(main, "cloud", unexpected)
    monkeypatch.setenv("AF_MONTHLY_CALLS", "1")
    path = tmp_path / "ledger.sqlite3"
    with closing(connection(path)) as db, db:
        db.execute(ledger.SCHEMA)
        db.execute(
            "INSERT INTO calls (id, at, route, status) VALUES (?, ?, 'cloud', 'unknown')",
            (str(uuid4()), "2026-01-01T00:00:00+00:00"),
        )
    rejected = client.post("/tasks", json=task("cloud", allow_cloud=True), headers=HEADERS)
    assert rejected.status_code == 429
    assert rejected.json()["detail"] == "UTC cloud call quota exhausted"
    assert client.post("/tasks", json=task(), headers=HEADERS).status_code == 200


def use_sdk_transport(monkeypatch, transport):
    def sdk(**kwargs):
        return AsyncOpenAI(**kwargs, http_client=httpx2.AsyncClient(
            transport=httpx2.MockTransport(transport)
        ))

    monkeypatch.setattr(main, "AsyncOpenAI", sdk)


def test_sdk_responses_request_limits_and_storage(client, monkeypatch):

    captured = []

    def transport(request):
        captured.append((request.url.path, json.loads(request.content)))
        return httpx2.Response(400, json={"error": {"message": "mock-only"}})

    use_sdk_transport(monkeypatch, transport)
    result = client.post("/tasks", json=task("cloud", allow_cloud=True), headers=HEADERS)
    assert result.status_code == 502
    assert len(captured) == 1
    url, payload = captured[0]
    assert url == "/v1/responses"
    assert payload["model"] == main.CLOUD_MODEL
    assert payload["store"] is False
    assert payload["max_output_tokens"] == 700
    assert not payload.get("tools")


@pytest.mark.parametrize(("failure", "status"), [("insufficient_quota", 502), ("timeout", 504)])
def test_sdk_quota_and_timeout_do_not_retry(client, monkeypatch, tmp_path, failure, status):
    requests = []

    def transport(request):
        requests.append(request.url.path)
        if failure == "timeout":
            raise httpx2.ReadTimeout("simulated provider timeout", request=request)
        return httpx2.Response(429, json={"error": {"message": "simulation", "code": failure}})

    use_sdk_transport(monkeypatch, transport)
    original = task("cloud", allow_cloud=True)
    assert client.post("/tasks", json=original, headers=HEADERS).status_code == status
    assert client.post("/tasks", json=original, headers=HEADERS).status_code == 409
    fresh = task("cloud", allow_cloud=True)
    assert client.post("/tasks", json=fresh, headers=HEADERS).status_code == 429
    lookup = client.get("/tasks/" + original["request_id"], headers=HEADERS).json()
    assert lookup["status"] == "unknown"
    assert client.get("/tasks/" + fresh["request_id"], headers=HEADERS).status_code == 404
    assert requests == ["/v1/responses"]
    with closing(connection(tmp_path / "ledger.sqlite3")) as db:
        assert db.execute("SELECT id, status, input_tokens, output_tokens FROM calls").fetchall() == [
            (original["request_id"], "unknown", None, None)
        ]


def test_local_transport_timeout_reports_unknown(client, monkeypatch, tmp_path):
    monkeypatch.setenv("AF_LOCAL_ENABLED", "1")

    async def timeout(text):
        raise httpx.ReadTimeout("simulated local timeout")

    monkeypatch.setattr(main, "local", timeout)
    original = task("local")
    assert client.post("/tasks", json=original, headers=HEADERS).status_code == 504
    with closing(connection(tmp_path / "ledger.sqlite3")) as db:
        assert db.execute("SELECT id, route, status FROM calls").fetchall() == [
            (original["request_id"], "local", "unknown")
        ]
