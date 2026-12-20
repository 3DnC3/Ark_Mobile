-- Manual pack schema, version 1.
-- The app opens this file read-only. It does not create or migrate it.
-- Rebuild the sample with: python tools/pack/validate_pack.py --write

PRAGMA user_version = 1;

CREATE TABLE pack_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE documents (
    document_id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    source_name TEXT NOT NULL,
    source TEXT NOT NULL
);

CREATE TABLE chunks (
    chunk_id INTEGER PRIMARY KEY,
    document_id TEXT NOT NULL REFERENCES documents(document_id),
    source_name TEXT NOT NULL,
    page_number INTEGER,
    section_title TEXT NOT NULL DEFAULT '',
    body TEXT NOT NULL,
    ordinal INTEGER NOT NULL,
    kind TEXT NOT NULL DEFAULT 'passage'
);

CREATE TABLE embeddings (
    chunk_id INTEGER PRIMARY KEY REFERENCES chunks(chunk_id),
    vector BLOB NOT NULL
);

CREATE VIRTUAL TABLE chunks_fts USING fts5(
    body,
    section_title,
    source_name,
    content='chunks',
    content_rowid='chunk_id',
    tokenize='unicode61'
);

CREATE TRIGGER chunks_ai AFTER INSERT ON chunks BEGIN
    INSERT INTO chunks_fts(rowid, body, section_title, source_name)
    VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
END;

CREATE TRIGGER chunks_ad AFTER DELETE ON chunks BEGIN
    INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
    VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
END;

CREATE TRIGGER chunks_au AFTER UPDATE ON chunks BEGIN
    INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
    VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
    INSERT INTO chunks_fts(rowid, body, section_title, source_name)
    VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
END;
