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

