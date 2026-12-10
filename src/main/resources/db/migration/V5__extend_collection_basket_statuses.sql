ALTER TABLE collection_basket
    DROP CONSTRAINT collection_basket_status_check,
    ALTER COLUMN status TYPE varchar(24),
    ADD CONSTRAINT collection_basket_status_check
        CHECK (status IN ('DRAFT', 'OPEN', 'REGISTRATION_CLOSED', 'PAID', 'COMPLETED'));
