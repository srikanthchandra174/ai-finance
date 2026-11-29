-- Official-source passages for retrieval (Phase 3). Rebuilt from the knowledge folder; holds no user data.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE knowledge_chunk (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    file_name      VARCHAR(255)  NOT NULL,
    chunk_index    INT           NOT NULL,
    content_hash   VARCHAR(64)   NOT NULL,
    source         VARCHAR(20)   NOT NULL CHECK (source IN ('INCOME_TAX', 'EPFO', 'PFRDA', 'SEBI', 'RBI')),
    title          VARCHAR(300)  NOT NULL,
    source_url     VARCHAR(1000) NOT NULL,
    source_date    DATE          NOT NULL,
    effective_date DATE          NOT NULL,
    page           INT,
    content        TEXT          NOT NULL,
    -- 1536 = text-embedding-3-small. No ANN index: an exact scan is fast enough for a hand-picked corpus.
    embedding      vector(1536)  NOT NULL,
    UNIQUE (file_name, chunk_index)
);
