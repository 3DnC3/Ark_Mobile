"""Build and check a manual pack. Run from the repo root.

    python tools/pack/validate_pack.py --write
    python tools/pack/validate_pack.py

The sample text is placeholder drill copy. It is not a procedure.
"""

from __future__ import annotations

import argparse
import sqlite3
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCHEMA = Path(__file__).with_name("pack_schema.sql")
DEFAULT_PACK = Path(__file__).with_name("sample_pack.sqlite")

REQUIRED_META = {
    "pack_version": "1",
    "embedding_model_name": "BAAI/bge-small-en-v1.5",
    "embedding_model_version": "1.5",
    "embedding_dimension": "384",
    "tokenizer": "bert-wordpiece-uncased",
    "pooling": "cls",
    "normalization": "l2",
    "query_prefix": "Represent this sentence for searching relevant passages: ",
    "max_sequence_length": "512",
}

SAMPLE_DOCUMENTS = [
    (
        "placeholder-manual",
        "PLACEHOLDER Manual",
        "Placeholder source",
        "placeholder://manual",
    ),
    (
        "placeholder-table",
        "PLACEHOLDER Table",
        "Placeholder table",
        "placeholder://table",
    ),
]

SAMPLE_CHUNKS = [
    (
        1,
        "placeholder-manual",
        "Placeholder source",
        1,
        "Alpha note",
        "PLACEHOLDER alpha signal is marked sample alpha. This is not a real procedure.",
        0,
        "passage",
    ),
    (
        2,
        "placeholder-manual",
        "Placeholder source",
        2,
        "Bravo note",
        "PLACEHOLDER bravo signal is marked sample bravo. This is not a real procedure.",
        1,
        "passage",
    ),
    (
        3,
        "placeholder-manual",
        "Placeholder source",
        3,
        "Shared note",
        "PLACEHOLDER shared sample appears in the general notes. This is not a real procedure.",
        2,
        "passage",
    ),
    (
        4,
        "placeholder-table",
        "Placeholder table",
        4,
        "Table sample / column one",
        "PLACEHOLDER column one value. This is not a real procedure.",
        0,
        "table_cell",
    ),
    (
        5,
        "placeholder-table",
        "Placeholder table",
        4,
        "Table sample / column two",
        "PLACEHOLDER column two value. This is not a real procedure.",
        1,
        "table_cell",
    ),
    (
        6,
        "placeholder-manual",
        "Placeholder source",
        5,
        "Weather note",
        "PLACEHOLDER weather forecast for the drill. This is not a real procedure.",
        3,
        "passage",
    ),
]


def connect(path: Path) -> sqlite3.Connection:
    con = sqlite3.connect(path)
    con.row_factory = sqlite3.Row
    return con


def write_sample(path: Path) -> None:
    if path.exists():
        path.unlink()
    con = connect(path)
    try:
        con.executescript(SCHEMA.read_text(encoding="utf-8"))
        meta = dict(REQUIRED_META)
        meta["embeddings_ready"] = "0"
        con.executemany(
            "INSERT INTO pack_meta (key, value) VALUES (?, ?)",
            list(meta.items()),
        )
        con.executemany(
            """
            INSERT INTO documents (document_id, title, source_name, source)
            VALUES (?, ?, ?, ?)
            """,
            SAMPLE_DOCUMENTS,
        )
        con.executemany(
            """
            INSERT INTO chunks (
                chunk_id, document_id, source_name, page_number, section_title,
                body, ordinal, kind
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            SAMPLE_CHUNKS,
        )
        con.commit()
    finally:
        con.close()
    print(f"wrote {path}")


def fail(message: str) -> None:
    print(f"FAIL {message}")
    raise SystemExit(1)


def validate(path: Path) -> None:
    if not path.is_file():
        fail(f"missing pack {path}")
    con = connect(path)
    try:
        user_version = con.execute("PRAGMA user_version").fetchone()[0]
        if user_version != 1:
            fail(f"user_version is {user_version}, expected 1")
        print(f"user_version={user_version}")

        tables = {
            row[0]
            for row in con.execute(
                "SELECT name FROM sqlite_master WHERE type IN ('table', 'trigger')"
            )
        }
        for name in (
            "pack_meta",
            "documents",
            "chunks",
            "embeddings",
            "chunks_fts",
            "chunks_ai",
            "chunks_ad",
            "chunks_au",
        ):
            if name not in tables:
                fail(f"missing {name}")
        print("tables=pack_meta,documents,chunks,embeddings,chunks_fts")
        print("triggers=chunks_ai,chunks_ad,chunks_au")

        meta = {
            row["key"]: row["value"]
            for row in con.execute("SELECT key, value FROM pack_meta")
        }
        for key, expected in REQUIRED_META.items():
            if meta.get(key) != expected:
                fail(f"{key} is {meta.get(key)!r}, expected {expected!r}")
        ready = meta.get("embeddings_ready")
        if ready not in ("0", "1"):
            fail(f"embeddings_ready is {ready!r}")
        print(f"embeddings_ready={ready}")
        print(f"embedding_model={meta['embedding_model_name']} {meta['embedding_model_version']}")

        dimension = int(meta["embedding_dimension"])
        chunk_count = con.execute("SELECT COUNT(*) FROM chunks").fetchone()[0]
        fts_count = con.execute("SELECT COUNT(*) FROM chunks_fts").fetchone()[0]
        if fts_count != chunk_count:
            fail(f"fts rows {fts_count} != chunks {chunk_count}")
        print(f"chunks={chunk_count} fts={fts_count}")

        orphan = con.execute(
            """
            SELECT COUNT(*) FROM chunks
            WHERE document_id NOT IN (SELECT document_id FROM documents)
               OR source_name NOT IN (
                    SELECT source_name FROM documents WHERE documents.document_id = chunks.document_id
               )
            """
        ).fetchone()[0]
        if orphan:
            fail(f"{orphan} chunks do not match their document")

        vectors = con.execute("SELECT chunk_id, vector FROM embeddings").fetchall()
        if ready == "0" and vectors:
            fail("embeddings_ready is 0 but embeddings has rows")
        if ready == "1" and len(vectors) != chunk_count:
            fail(f"embeddings {len(vectors)} != chunks {chunk_count}")
        for row in vectors:
            blob = row["vector"]
            if len(blob) != dimension * 4:
                fail(f"chunk {row['chunk_id']} vector is {len(blob)} bytes")
            values = struct.unpack("<" + "f" * dimension, blob)
            norm = sum(value * value for value in values) ** 0.5
            if abs(norm - 1.0) > 0.01:
                fail(f"chunk {row['chunk_id']} L2 norm is {norm:.4f}")
        print(f"embeddings={len(vectors)}")
        print("OK")
    finally:
        con.close()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("pack", nargs="?", type=Path, default=DEFAULT_PACK)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    if args.write:
        write_sample(args.pack)
    validate(args.pack)


if __name__ == "__main__":
    sys.exit(main())
