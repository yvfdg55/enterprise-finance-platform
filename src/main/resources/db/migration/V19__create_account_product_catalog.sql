CREATE TABLE account_products (
    product_id UUID PRIMARY KEY,
    product_code VARCHAR(64) NOT NULL UNIQUE
        CHECK (product_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    product_type VARCHAR(24) NOT NULL
        CHECK (product_type IN ('CURRENT_ACCOUNT', 'SAVINGS_ACCOUNT', 'TERM_DEPOSIT')),
    name_en VARCHAR(160) NOT NULL CHECK (length(btrim(name_en)) > 0),
    name_ar VARCHAR(160) NOT NULL CHECK (length(btrim(name_ar)) > 0),
    description_en TEXT CHECK (description_en IS NULL OR length(btrim(description_en)) > 0),
    description_ar TEXT CHECK (description_ar IS NULL OR length(btrim(description_ar)) > 0),
    minimum_balance NUMERIC(38, 8)
        CHECK (minimum_balance IS NULL OR (minimum_balance >= 0 AND minimum_balance < 1000000000000000000000000000000)),
    maximum_balance NUMERIC(38, 8)
        CHECK (maximum_balance IS NULL OR (maximum_balance >= 0 AND maximum_balance < 1000000000000000000000000000000)),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'ACTIVE', 'SUSPENDED')),
    created_by_user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (maximum_balance IS NULL OR minimum_balance IS NULL OR maximum_balance >= minimum_balance)
);

CREATE TABLE account_product_currencies (
    product_id UUID NOT NULL REFERENCES account_products(product_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    PRIMARY KEY (product_id, currency_code)
);

CREATE FUNCTION account_product_status_transition_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'An account product must be created as a draft'
                USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.status = NEW.status THEN
        RETURN NEW;
    END IF;

    IF OLD.status = 'DRAFT' AND NEW.status = 'ACTIVE' THEN
        IF NOT EXISTS (
            SELECT 1 FROM account_product_currencies
            WHERE product_id = NEW.product_id
        ) THEN
            RAISE EXCEPTION 'An account product must support at least one currency before activation'
                USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status <> 'ACTIVE' OR NEW.status <> 'SUSPENDED' THEN
        RAISE EXCEPTION 'Account product status transition is not permitted'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER account_product_status_transition_guard_trigger
    BEFORE INSERT OR UPDATE OF status ON account_products
    FOR EACH ROW EXECUTE FUNCTION account_product_status_transition_guard();

CREATE INDEX idx_account_products_status_type
    ON account_products(status, product_type, product_code);

CREATE INDEX idx_account_product_currencies_currency
    ON account_product_currencies(currency_code, product_id);
