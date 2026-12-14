"""Loading (JSONL export or server SQLite), cleaning, weights and the time split (spec 3, 4.1-4.3)."""

import json
import sqlite3
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import pandas as pd

from .schema import DatasetRow

COLUMNS = list(DatasetRow.model_fields)
NUMERIC_COLUMNS = {"posted_at": "int64", "label": "int64", "weight": "float64", "duplicates": "int64"}
SOURCE_PRIORITY = {"manual": 0, "rule": 1, "behavior_click": 2, "behavior_swipe": 2}
TRAIN_SHARE = 0.8


@dataclass
class Loaded:
    rows: pd.DataFrame
    invalid: int  # skipped lines or table rows; their content is never logged


def load(path: str | Path) -> Loaded:
    """Reads a JSONL file or a SQLite database with a `labels` table into the same frame."""
    path = Path(path)
    if not path.is_file():
        raise FileNotFoundError(f"input not found: {path}")
    with path.open("rb") as stream:
        is_sqlite = stream.read(16) == b"SQLite format 3\x00"
    raw = _sqlite_records(path) if is_sqlite else _jsonl_records(path)

    records, invalid = [], 0
    for item in raw:
        try:
            if isinstance(item, bytes):
                item = json.loads(item.decode("utf-8-sig"))
            records.append(DatasetRow.model_validate(item).model_dump())
        except ValueError:  # bad UTF-8, bad JSON and schema violations
            invalid += 1

    # Object dtype keeps a missing category or channel as None; pandas would otherwise turn it into NaN.
    rows = pd.DataFrame(records, columns=COLUMNS, dtype=object).astype(NUMERIC_COLUMNS)
    return Loaded(rows, invalid)


def _jsonl_records(path: Path):
    with path.open("rb") as stream:
        for line in stream:
            if line.strip():
                yield line


def _sqlite_records(path: Path):
    with closing(sqlite3.connect(f"{path.resolve().as_uri()}?mode=ro", uri=True)) as connection:
        connection.row_factory = sqlite3.Row
        for row in connection.execute("SELECT * FROM labels"):
            yield dict(row)


def clean(rows: pd.DataFrame, manual_only: bool = False) -> pd.DataFrame:
    """
    One row per (app, title, text), oldest first. Conflicting labels: manual > rule > behaviour, then the newer one.
    A mass mailing raises the weight of its row, at most twice.
    """
    ranked = rows.assign(_priority=rows["label_source"].map(SOURCE_PRIORITY))
    ranked = ranked.sort_values(["_priority", "posted_at"], ascending=[True, False], kind="stable")
    unique = ranked.drop_duplicates(["app", "title", "text"]).drop(columns="_priority")
    factor = np.minimum(1 + np.log2(unique["duplicates"].to_numpy(dtype=float)), 2)
    unique = unique.assign(weight=unique["weight"] * factor)
    if manual_only:
        unique = unique[unique["label_source"] == "manual"]
    return unique.sort_values(["posted_at", "id"], kind="stable").reset_index(drop=True)


def split_by_time(rows: pd.DataFrame) -> tuple[pd.DataFrame, pd.DataFrame]:
    """The oldest 80% train; of the newest 20% only manual labels validate. `rows` must come from `clean`."""
    cut = int(len(rows) * TRAIN_SHARE)
    newest = rows.iloc[cut:]
    return rows.iloc[:cut], newest[newest["label_source"] == "manual"]
