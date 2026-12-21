CREATE TABLE notes (
    id UUID NOT NULL PRIMARY KEY,
    title TEXT NOT NULL,
    body TEXT,
    rank INTEGER,
    published BOOLEAN,
    author UUID,
    created_at TIMESTAMPTZ(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ(6) NOT NULL,
    version INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE search_outbox (
    seq BIGSERIAL NOT NULL PRIMARY KEY,
    record UUID NOT NULL,
    created_at TIMESTAMPTZ(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE FUNCTION queue_search_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('INSERT INTO %I.search_outbox (record) VALUES ($1)', TG_TABLE_SCHEMA)
        USING CASE WHEN TG_OP = 'DELETE' THEN OLD.id ELSE NEW.id END;
    RETURN NULL;
END;
$$;

CREATE TRIGGER notes_search_outbox
    AFTER INSERT OR DELETE OR UPDATE OF title, body, created_at ON notes
    FOR EACH ROW EXECUTE FUNCTION queue_search_change();
