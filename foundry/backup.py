import argparse
import os
from pathlib import Path
import shutil
import sys
import tempfile

from .ledger import backup

parser = argparse.ArgumentParser()
parser.add_argument("output", help="New destination path, or - for stdout")
args = parser.parse_args()
source = Path(os.getenv("AF_DB", "data/ledger.sqlite3"))
if args.output == "-":
    with tempfile.TemporaryDirectory() as folder:
        snapshot = Path(folder) / "snapshot.sqlite3"
        backup(source, snapshot)
        with snapshot.open("rb") as file:
            shutil.copyfileobj(file, sys.stdout.buffer)
else:
    backup(source, Path(args.output))

