CREATE TABLE paid_basket (
    singleton_id smallint PRIMARY KEY CHECK (singleton_id = 1),
    journal jsonb CHECK (jsonb_typeof(journal) = 'object')
);

-- This row also serializes concurrent requests before a basket has been created.
INSERT INTO paid_basket (singleton_id) VALUES (1);
