ALTER TABLE payment_cards DROP CONSTRAINT IF EXISTS payment_cards_card_type_check;
ALTER TABLE payment_cards ADD CONSTRAINT payment_cards_card_type_check
    CHECK (card_type IN ('VIRTUAL', 'DIGITAL'));

ALTER TABLE payment_cards
    ADD COLUMN issuance_provider_code VARCHAR(64) NOT NULL DEFAULT 'LOCAL_DIGITAL'
    CHECK (issuance_provider_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$');
