ALTER TABLE collection_basket
    ADD COLUMN icon_png bytea CHECK (octet_length(icon_png) <= 18000);
