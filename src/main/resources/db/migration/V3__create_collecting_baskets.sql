CREATE TABLE collection_basket (
    id uuid PRIMARY KEY,
    organizer_id uuid NOT NULL REFERENCES app_user (id),
    invite_code uuid NOT NULL UNIQUE,
    title varchar(120) NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('DRAFT', 'OPEN'))
);

CREATE TABLE collection_basket_member (
    basket_id uuid NOT NULL REFERENCES collection_basket (id),
    user_id uuid NOT NULL REFERENCES app_user (id),
    PRIMARY KEY (basket_id, user_id)
);

CREATE INDEX collection_basket_member_user_idx
    ON collection_basket_member (user_id, basket_id);

CREATE TABLE collection_basket_item (
    basket_id uuid NOT NULL REFERENCES collection_basket (id),
    id uuid NOT NULL,
    title varchar(120) NOT NULL,
    amount_kopecks bigint NOT NULL CHECK (amount_kopecks >= 0),
    PRIMARY KEY (basket_id, id)
);

CREATE TABLE collection_item_participant (
    basket_id uuid NOT NULL,
    item_id uuid NOT NULL,
    user_id uuid NOT NULL,
    PRIMARY KEY (basket_id, item_id, user_id),
    FOREIGN KEY (basket_id, item_id) REFERENCES collection_basket_item (basket_id, id),
    FOREIGN KEY (basket_id, user_id) REFERENCES collection_basket_member (basket_id, user_id)
);
