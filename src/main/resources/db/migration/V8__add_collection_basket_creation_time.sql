ALTER TABLE collection_basket ADD COLUMN created_at timestamptz;
ALTER TABLE collection_basket ALTER COLUMN created_at SET DEFAULT clock_timestamp();
