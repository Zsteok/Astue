from uuid import uuid4

import httpx
import pytest
from fastapi.testclient import TestClient

from foundry import main
from foundry.ledger import backup, connection
from contextlib import closing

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


def test_cloud_requires_consent(client):
    assert client.post("/tasks", json=task("cloud"), headers=HEADERS).status_code == 403


def test_local_disable(client):
    assert client.post("/tasks", json=task("local"), headers=HEADERS).status_code == 503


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
    assert client.post("/tasks", json=task("cloud", allow_cloud=True),
                       headers=HEADERS).json()["output_tokens"] == 20
    assert client.post("/tasks", json=task("cloud", allow_cloud=True),
                       headers=HEADERS).status_code == 429
    target = tmp_path / "backup.sqlite3"
    backup(tmp_path / "ledger.sqlite3", target)
    with closing(connection(target)) as db:
        assert db.execute("SELECT output_tokens FROM calls").fetchall() == [(20,)]


def test_sdk_responses_request_limits_and_storage(client, monkeypatch):
    import json

    import httpx2
    from openai import AsyncOpenAI

    captured = []

    def transport(request):
        captured.append((request.url.path, json.loads(request.content)))
        return httpx2.Response(400, json={"error": {"message": "mock-only"}})

    def sdk(**kwargs):
        return AsyncOpenAI(**kwargs, http_client=httpx2.AsyncClient(
            transport=httpx2.MockTransport(transport)
        ))

    monkeypatch.setattr(main, "AsyncOpenAI", sdk)
    result = client.post("/tasks", json=task("cloud", allow_cloud=True), headers=HEADERS)
    assert result.status_code == 502
    assert len(captured) == 1
    url, payload = captured[0]
    assert url == "/v1/responses"
    assert payload["model"] == main.CLOUD_MODEL
    assert payload["store"] is False
    assert payload["max_output_tokens"] == 700
    assert not payload.get("tools")
