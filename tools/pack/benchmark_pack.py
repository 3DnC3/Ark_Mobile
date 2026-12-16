"""Recall@3 for a manual pack. The score math matches PackRanker.kt.

    python tools/pack/benchmark_pack.py

Vectors are skipped when embeddings_ready is 0. This run does not load an
embedder model.
"""

from __future__ import annotations

import argparse
import json
import re
import sqlite3
import sys
from pathlib import Path

DEFAULT_PACK = Path(__file__).with_name("sample_pack.sqlite")
DEFAULT_QUERIES = Path(__file__).with_name("sample_queries.json")
TOKEN = re.compile(r"[^\W_]+", re.UNICODE)


def fts_match(query: str) -> str | None:
    tokens = [part.lower() for part in TOKEN.findall(query) if part]
    if not tokens:
        return None
    return " OR ".join('"' + token.replace('"', '""') + '"' for token in tokens)


def search(con: sqlite3.Connection, query: str) -> list[int]:
    match = fts_match(query)
    if match is None:
        return []
    rows = con.execute(
        """
        SELECT chunks.chunk_id AS chunk_id, bm25(chunks_fts) AS rank
        FROM chunks_fts
        JOIN chunks ON chunks.chunk_id = chunks_fts.rowid
        WHERE chunks_fts MATCH ?
        ORDER BY rank ASC, chunks.chunk_id ASC
        LIMIT 40
        """,
        (match,),
    ).fetchall()
    # bm25 is lower-is-better. PackRanker turns that into a higher-is-better
    # score and keeps chunk_id as the tie break. The SQL order is that order
    # when every hit has an FTS score and no vector score.
    return [row[0] for row in rows]


def recall(relevant: list[int], ranked: list[int]) -> float:
    if not relevant:
        return 0.0
    top = set(ranked[:3])
    return len(top.intersection(relevant)) / len(relevant)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("pack", nargs="?", type=Path, default=DEFAULT_PACK)
    parser.add_argument("--queries", type=Path, default=DEFAULT_QUERIES)
    args = parser.parse_args()
    con = sqlite3.connect(args.pack)
    ready = con.execute(
        "SELECT value FROM pack_meta WHERE key = 'embeddings_ready'"
    ).fetchone()
    print(f"embeddings_ready={ready[0] if ready else 'missing'}")
    print("vector_leg=skipped")
    payload = json.loads(args.queries.read_text(encoding="utf-8"))
    buckets: dict[str, list[float]] = {}
    for item in payload["queries"]:
        ranked = search(con, item["text"])
        score = recall(item["relevantChunkIds"], ranked)
        buckets.setdefault(item["bucket"], []).append(score)
        top = ",".join(str(chunk_id) for chunk_id in ranked[:3]) or "-"
        print(
            f"query={item['id']} bucket={item['bucket']} "
            f"recall@3={score:.3f} top={top}"
        )
    for bucket, scores in buckets.items():
        mean = sum(scores) / len(scores)
        print(f"bucket={bucket} n={len(scores)} recall@3={mean:.3f}")
    con.close()


if __name__ == "__main__":
    sys.exit(main())
