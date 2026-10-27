CREATE OR REPLACE FUNCTION account_product_channel_branch_limit_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    product_status VARCHAR(16);
BEGIN
    IF TG_OP = 'DELETE' THEN
        SELECT status INTO product_status FROM account_products WHERE product_id = OLD.product_id;
    ELSE
        SELECT status INTO product_status FROM account_products WHERE product_id = NEW.product_id;
    END IF;

    IF product_status IS NULL THEN
        RAISE EXCEPTION 'The account product for the channel limit does not exist' USING ERRCODE = '23503';
    END IF;
    IF product_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Channel and branch limits cannot be changed after product activation'
            USING ERRCODE = '55000';
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.branch_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM bank_branches b WHERE b.branch_id = NEW.branch_id AND b.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'A channel and branch limit requires an active branch' USING ERRCODE = '23514';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;
