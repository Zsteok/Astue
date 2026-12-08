import sqlite3
from contextlib import closing
from datetime import datetime, timezone
from pathlib import Path

SCHEMA = """CREATE TABLE IF NOT EXISTS calls (
    id TEXT PRIMARY KEY, at TEXT NOT NULL, route TEXT NOT NULL,
    status TEXT NOT NULL, input_tokens INTEGER, output_tokens INTEGER
)"""


class Duplicate(Exception):
    pass


class BudgetExceeded(Exception):
    pass


def connection(path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    return sqlite3.connect(path, timeout=5)


def task_status(path: Path, request_id: str) -> dict | None:
    if not path.is_file():
        return None
    uri = path.resolve().as_uri()
    if not uri.startswith("file:///"):
        # SQLite needs an empty authority for a Windows UNC path.
        uri = "file:////" + uri.removeprefix("file://")
    try:
        with closing(sqlite3.connect(uri + "?mode=ro", uri=True, timeout=5)) as db:
            calls = db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='calls'").fetchone()
            if calls is None:
                return None
            db.row_factory = sqlite3.Row
            row = db.execute(
                """SELECT id AS request_id, at AS accepted_at, route, status, input_tokens, output_tokens
                   FROM calls WHERE id=?""",
                (request_id,),
            ).fetchone()
            return dict(row) if row else None
    except sqlite3.OperationalError as exc:
        if exc.sqlite_errorcode == sqlite3.SQLITE_CANTOPEN and not path.exists():
            return None
        raise


def claim(path, request_id, route, daily, monthly):
    now = datetime.now(timezone.utc).isoformat()
    with closing(connection(path)) as db, db:
        db.execute(SCHEMA)
        db.execute("BEGIN IMMEDIATE")
        if db.execute("SELECT 1 FROM calls WHERE id=?", (request_id,)).fetchone():
            raise Duplicate
        if route == "cloud":
            for prefix, limit in ((now[:10], daily), (now[:7], monthly)):
                count = db.execute(
                    "SELECT COUNT(*) FROM calls WHERE route='cloud' AND at LIKE ?",
                    (prefix + "%",),
                ).fetchone()[0]
                if count >= limit:
                    raise BudgetExceeded
        db.execute("INSERT INTO calls VALUES (?, ?, ?, 'started', NULL, NULL)",
                   (request_id, now, route))


def finish(path, request_id, status, input_tokens=None, output_tokens=None):
    with closing(connection(path)) as db, db:
        db.execute("UPDATE calls SET status=?, input_tokens=?, output_tokens=? WHERE id=?",
                   (status, input_tokens, output_tokens, request_id))


def backup(source: Path, target: Path):
    if not source.is_file():
        raise FileNotFoundError(source)
    with target.open("xb"):
        pass
    try:
        with closing(sqlite3.connect(source)) as origin, closing(sqlite3.connect(target)) as dest:
            origin.backup(dest)
            if dest.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
                raise RuntimeError("Backup integrity check failed")
    except BaseException:
        target.unlink(missing_ok=True)
        raise

