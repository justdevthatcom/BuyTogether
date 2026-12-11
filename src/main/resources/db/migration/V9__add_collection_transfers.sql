CREATE TABLE collection_transfer (
    basket_id uuid NOT NULL,
    payer_id uuid NOT NULL,
    recipient_id uuid NOT NULL,
    amount_kopecks bigint NOT NULL CHECK (amount_kopecks > 0),
    status varchar(12) NOT NULL CHECK (status IN ('PENDING', 'SENT', 'RECEIVED')),
    PRIMARY KEY (basket_id, payer_id),
    FOREIGN KEY (basket_id, payer_id) REFERENCES collection_basket_member (basket_id, user_id),
    FOREIGN KEY (basket_id, recipient_id) REFERENCES collection_basket_member (basket_id, user_id),
    CHECK (payer_id <> recipient_id)
);

-- Seed only previously closed registrations. Earlier paid or completed baskets have no transfer history.
WITH shares AS (
    SELECT p.basket_id, p.user_id, b.organizer_id, i.amount_kopecks,
           count(*) OVER item_participants AS participants,
           row_number() OVER (item_participants ORDER BY p.user_id) AS participant_number
    FROM collection_item_participant p
    JOIN collection_basket_item i ON i.basket_id = p.basket_id AND i.id = p.item_id
    JOIN collection_basket b ON b.id = p.basket_id
    WHERE b.status = 'REGISTRATION_CLOSED'
    WINDOW item_participants AS (PARTITION BY p.basket_id, p.item_id)
), totals AS (
    SELECT basket_id, user_id, organizer_id,
           sum(amount_kopecks / participants +
               CASE WHEN participant_number <= amount_kopecks % participants THEN 1 ELSE 0 END) AS amount
    FROM shares
    WHERE user_id <> organizer_id
    GROUP BY basket_id, user_id, organizer_id
)
INSERT INTO collection_transfer (basket_id, payer_id, recipient_id, amount_kopecks, status)
SELECT basket_id, user_id, organizer_id, amount, 'PENDING'
FROM totals WHERE amount > 0;
