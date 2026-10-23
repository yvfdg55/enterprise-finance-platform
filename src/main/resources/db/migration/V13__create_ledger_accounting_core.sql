CREATE SEQUENCE ledger_entry_reference_seq START WITH 1 INCREMENT BY 1;

-- No currency is enabled by default. Currency precision and rounding must be configured explicitly.
CREATE TABLE ledger_currency_policies (
    currency_code VARCHAR(3) PRIMARY KEY CHECK (currency_code ~ '^[A-Z]{3}$'),
    fraction_digits SMALLINT NOT NULL CHECK (fraction_digits BETWEEN 0 AND 8),
    rounding_mode VARCHAR(16) NOT NULL CHECK (rounding_mode IN
        ('UP', 'DOWN', 'CEILING', 'FLOOR', 'HALF_UP', 'HALF_DOWN', 'HALF_EVEN')),
    configured_by_user_id UUID NOT NULL,
    configured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE ledger_accounts (
    account_id UUID PRIMARY KEY,
    account_code VARCHAR(32) NOT NULL UNIQUE CHECK (account_code ~ '^[A-Z0-9][A-Z0-9._-]{0,31}$'),
    account_type VARCHAR(16) NOT NULL CHECK
        (account_type IN ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE')),
    parent_account_id UUID REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    name_en VARCHAR(160) NOT NULL CHECK (length(btrim(name_en)) > 0),
    name_ar VARCHAR(160) NOT NULL CHECK (length(btrim(name_ar)) > 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by_user_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (parent_account_id IS NULL OR parent_account_id <> account_id)
);

CREATE INDEX idx_ledger_accounts_parent ON ledger_accounts(parent_account_id);
CREATE INDEX idx_ledger_accounts_type_active ON ledger_accounts(account_type, active, account_code);

CREATE TABLE ledger_journal_entries (
    entry_id UUID PRIMARY KEY,
    reference VARCHAR(32) NOT NULL UNIQUE CHECK (reference ~ '^LJ-[0-9]{12}$'),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'POSTED', 'REVERSED')),
    currency_code VARCHAR(3) NOT NULL REFERENCES ledger_currency_policies(currency_code) ON DELETE RESTRICT,
    source_code VARCHAR(64) NOT NULL CHECK (source_code ~ '^[A-Z][A-Z0-9_.-]{0,63}$'),
    source_id UUID,
    correlation_id VARCHAR(64) NOT NULL CHECK (correlation_id ~ '^[A-Za-z0-9_-]{1,64}$'),
    reason_code VARCHAR(64) NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    created_by_user_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    posted_by_user_id UUID,
    posted_at TIMESTAMPTZ,
    reversal_of_entry_id UUID UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    UNIQUE (entry_id, currency_code),
    CHECK (reversal_of_entry_id IS NULL OR reversal_of_entry_id <> entry_id),
    CHECK ((status = 'DRAFT' AND posted_at IS NULL AND posted_by_user_id IS NULL)
        OR (status IN ('POSTED', 'REVERSED') AND posted_at IS NOT NULL AND posted_by_user_id IS NOT NULL))
);

CREATE INDEX idx_ledger_entries_status_created ON ledger_journal_entries(status, created_at DESC);
CREATE INDEX idx_ledger_entries_currency_posted ON ledger_journal_entries(currency_code, posted_at DESC)
    WHERE status IN ('POSTED', 'REVERSED');
CREATE INDEX idx_ledger_entries_reversal ON ledger_journal_entries(reversal_of_entry_id)
    WHERE reversal_of_entry_id IS NOT NULL;

CREATE TABLE ledger_journal_lines (
    line_id UUID PRIMARY KEY,
    entry_id UUID NOT NULL,
    line_number SMALLINT NOT NULL CHECK (line_number > 0),
    account_id UUID NOT NULL REFERENCES ledger_accounts(account_id) ON DELETE RESTRICT,
    currency_code VARCHAR(3) NOT NULL,
    side VARCHAR(8) NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    amount NUMERIC NOT NULL CHECK (amount > 0 AND amount = round(amount, 8)),
    reason_code VARCHAR(64) CHECK (reason_code IS NULL OR reason_code ~ '^[A-Z][A-Z0-9_-]{0,63}$'),
    UNIQUE (entry_id, line_number),
    FOREIGN KEY (entry_id, currency_code)
        REFERENCES ledger_journal_entries(entry_id, currency_code) ON DELETE RESTRICT
);

CREATE INDEX idx_ledger_lines_account_entry ON ledger_journal_lines(account_id, entry_id);
CREATE INDEX idx_ledger_lines_entry ON ledger_journal_lines(entry_id, line_number);

CREATE TABLE ledger_idempotency_requests (
    idempotency_key_hash CHAR(64) PRIMARY KEY CHECK (idempotency_key_hash ~ '^[0-9a-f]{64}$'),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    entry_id UUID UNIQUE REFERENCES ledger_journal_entries(entry_id) ON DELETE RESTRICT,
    claimed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE FUNCTION ledger_reject_truncate() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Ledger history and keys cannot be truncated' USING ERRCODE = '55000';
    RETURN NULL;
END;
$$;

CREATE FUNCTION ledger_currency_policy_immutable() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Currency policies are immutable after configuration' USING ERRCODE = '55000';
    RETURN NULL;
END;
$$;

CREATE TRIGGER ledger_currency_policy_no_update_delete
    BEFORE UPDATE OR DELETE ON ledger_currency_policies
    FOR EACH ROW EXECUTE FUNCTION ledger_currency_policy_immutable();
CREATE TRIGGER ledger_currency_policy_no_truncate
    BEFORE TRUNCATE ON ledger_currency_policies
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();

CREATE FUNCTION ledger_account_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    parent_type VARCHAR(16);
    parent_active BOOLEAN;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.parent_account_id IS NOT NULL THEN
            SELECT account_type, active INTO parent_type, parent_active
            FROM ledger_accounts WHERE account_id = NEW.parent_account_id FOR UPDATE;
            IF NOT FOUND OR NOT parent_active OR parent_type <> NEW.account_type THEN
                RAISE EXCEPTION 'Invalid ledger account parent' USING ERRCODE = '23514';
            END IF;
            IF EXISTS (
                SELECT 1 FROM ledger_journal_lines l
                JOIN ledger_journal_entries e ON e.entry_id = l.entry_id
                WHERE l.account_id = NEW.parent_account_id AND e.status IN ('POSTED', 'REVERSED')) THEN
                RAISE EXCEPTION 'A posted account cannot become a parent account' USING ERRCODE = '23514';
            END IF;
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.account_id IS DISTINCT FROM OLD.account_id
            OR NEW.account_code IS DISTINCT FROM OLD.account_code
            OR NEW.account_type IS DISTINCT FROM OLD.account_type
            OR NEW.parent_account_id IS DISTINCT FROM OLD.parent_account_id
            OR NEW.name_en IS DISTINCT FROM OLD.name_en
            OR NEW.name_ar IS DISTINCT FROM OLD.name_ar
            OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
            OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
            RAISE EXCEPTION 'Ledger account identity and labels are immutable' USING ERRCODE = '55000';
        END IF;
        IF OLD.active = FALSE OR NEW.active = TRUE THEN
            RAISE EXCEPTION 'Ledger account deactivation is terminal' USING ERRCODE = '55000';
        END IF;
        IF EXISTS (SELECT 1 FROM ledger_accounts child
                   WHERE child.parent_account_id = OLD.account_id AND child.active = TRUE) THEN
            RAISE EXCEPTION 'An account with active children cannot be deactivated' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'Unsupported ledger account mutation' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER ledger_accounts_guard_update
    BEFORE UPDATE ON ledger_accounts
    FOR EACH ROW EXECUTE FUNCTION ledger_account_guard();
CREATE TRIGGER ledger_accounts_reject_delete
    BEFORE DELETE ON ledger_accounts
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_truncate();
CREATE TRIGGER ledger_accounts_reject_truncate
    BEFORE TRUNCATE ON ledger_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();

CREATE FUNCTION ledger_entry_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    original_status VARCHAR(16);
    original_currency VARCHAR(3);
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' OR NEW.posted_at IS NOT NULL OR NEW.posted_by_user_id IS NOT NULL THEN
            RAISE EXCEPTION 'Ledger entries must be created as drafts' USING ERRCODE = '55000';
        END IF;
        IF NEW.reversal_of_entry_id IS NOT NULL THEN
            SELECT status, currency_code INTO original_status, original_currency
            FROM ledger_journal_entries WHERE entry_id = NEW.reversal_of_entry_id FOR UPDATE;
            IF NOT FOUND OR original_status <> 'POSTED' OR original_currency <> NEW.currency_code THEN
                RAISE EXCEPTION 'A reversal must reference a posted entry in the same currency' USING ERRCODE = '23514';
            END IF;
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.status = 'DRAFT' AND NEW.status = 'POSTED' THEN
            IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.reference IS DISTINCT FROM OLD.reference
                OR NEW.currency_code IS DISTINCT FROM OLD.currency_code OR NEW.source_code IS DISTINCT FROM OLD.source_code
                OR NEW.source_id IS DISTINCT FROM OLD.source_id OR NEW.correlation_id IS DISTINCT FROM OLD.correlation_id
                OR NEW.reason_code IS DISTINCT FROM OLD.reason_code OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
                OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.reversal_of_entry_id IS DISTINCT FROM OLD.reversal_of_entry_id
                OR NEW.posted_by_user_id IS NULL OR NEW.posted_at IS NULL THEN
                RAISE EXCEPTION 'Posting may only change draft status and posting metadata' USING ERRCODE = '55000';
            END IF;
            RETURN NEW;
        END IF;
        IF OLD.status = 'POSTED' AND NEW.status = 'REVERSED' THEN
            IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.reference IS DISTINCT FROM OLD.reference
                OR NEW.currency_code IS DISTINCT FROM OLD.currency_code OR NEW.source_code IS DISTINCT FROM OLD.source_code
                OR NEW.source_id IS DISTINCT FROM OLD.source_id OR NEW.correlation_id IS DISTINCT FROM OLD.correlation_id
                OR NEW.reason_code IS DISTINCT FROM OLD.reason_code OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
                OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.posted_by_user_id IS DISTINCT FROM OLD.posted_by_user_id
                OR NEW.posted_at IS DISTINCT FROM OLD.posted_at
                OR NEW.reversal_of_entry_id IS DISTINCT FROM OLD.reversal_of_entry_id
                OR NOT EXISTS (SELECT 1 FROM ledger_journal_entries reversal
                    WHERE reversal.reversal_of_entry_id = OLD.entry_id AND reversal.status = 'POSTED') THEN
                RAISE EXCEPTION 'Only a posted entry with its posted reversal may become reversed' USING ERRCODE = '55000';
            END IF;
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'Invalid ledger entry state transition or immutable entry update' USING ERRCODE = '55000';
    END IF;

    RAISE EXCEPTION 'Unsupported ledger entry mutation' USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER ledger_entries_guard_insert_update
    BEFORE INSERT OR UPDATE ON ledger_journal_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_entry_guard();
CREATE TRIGGER ledger_entries_reject_delete
    BEFORE DELETE ON ledger_journal_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_reject_truncate();
CREATE TRIGGER ledger_entries_reject_truncate
    BEFORE TRUNCATE ON ledger_journal_entries
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();

CREATE FUNCTION ledger_line_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    parent_status VARCHAR(16);
    target_entry UUID;
BEGIN
    IF TG_OP = 'INSERT' THEN
        target_entry := NEW.entry_id;
    ELSE
        target_entry := OLD.entry_id;
    END IF;
    SELECT status INTO parent_status FROM ledger_journal_entries
    WHERE entry_id = target_entry FOR UPDATE;
    IF NOT FOUND OR parent_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Only draft ledger lines may be changed' USING ERRCODE = '55000';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
        RAISE EXCEPTION 'A draft line cannot move between entries' USING ERRCODE = '55000';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_lines_guard_insert_update_delete
    BEFORE INSERT OR UPDATE OR DELETE ON ledger_journal_lines
    FOR EACH ROW EXECUTE FUNCTION ledger_line_guard();
CREATE TRIGGER ledger_lines_reject_truncate
    BEFORE TRUNCATE ON ledger_journal_lines
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();

CREATE FUNCTION ledger_validate_entry_before_post() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    policy_scale SMALLINT;
    original_status VARCHAR(16);
    original_currency VARCHAR(3);
    line_count BIGINT;
    original_line_count BIGINT;
BEGIN
    IF OLD.status <> 'DRAFT' OR NEW.status <> 'POSTED' THEN
        RETURN NEW;
    END IF;

    SELECT fraction_digits INTO policy_scale FROM ledger_currency_policies
    WHERE currency_code = NEW.currency_code;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Ledger currency policy is missing' USING ERRCODE = '23514';
    END IF;

    IF NEW.reversal_of_entry_id IS NULL THEN
        PERFORM account.account_id FROM ledger_accounts account
        JOIN ledger_journal_lines line ON line.account_id = account.account_id
        WHERE line.entry_id = NEW.entry_id
        ORDER BY account.account_id FOR UPDATE OF account;

        IF EXISTS (
            SELECT 1 FROM ledger_journal_lines line
            JOIN ledger_accounts account ON account.account_id = line.account_id
            WHERE line.entry_id = NEW.entry_id
              AND (account.active = FALSE OR EXISTS
                   (SELECT 1 FROM ledger_accounts child WHERE child.parent_account_id = account.account_id))) THEN
            RAISE EXCEPTION 'Only active leaf accounts may receive a new posting' USING ERRCODE = '23514';
        END IF;
    ELSE
        SELECT status, currency_code INTO original_status, original_currency
        FROM ledger_journal_entries WHERE entry_id = NEW.reversal_of_entry_id FOR UPDATE;
        IF NOT FOUND OR original_status <> 'POSTED' OR original_currency <> NEW.currency_code THEN
            RAISE EXCEPTION 'The original entry is not available for reversal' USING ERRCODE = '23514';
        END IF;
        SELECT COUNT(*) INTO line_count FROM ledger_journal_lines WHERE entry_id = NEW.entry_id;
        SELECT COUNT(*) INTO original_line_count FROM ledger_journal_lines
        WHERE entry_id = NEW.reversal_of_entry_id;
        IF line_count < 2 OR line_count <> original_line_count OR EXISTS (
            SELECT 1 FROM ledger_journal_lines reversal_line
            LEFT JOIN ledger_journal_lines original_line
              ON original_line.entry_id = NEW.reversal_of_entry_id
             AND original_line.line_number = reversal_line.line_number
             AND original_line.account_id = reversal_line.account_id
             AND original_line.currency_code = reversal_line.currency_code
             AND original_line.amount = reversal_line.amount
             AND original_line.side <> reversal_line.side
            WHERE reversal_line.entry_id = NEW.entry_id AND original_line.line_id IS NULL) THEN
            RAISE EXCEPTION 'A reversal must exactly invert the original lines' USING ERRCODE = '23514';
        END IF;
    END IF;

    IF EXISTS (SELECT 1 FROM ledger_journal_lines line
               WHERE line.entry_id = NEW.entry_id AND line.amount <> round(line.amount, policy_scale)) THEN
        RAISE EXCEPTION 'A ledger amount exceeds the configured currency precision' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ledger_validate_before_post
    BEFORE UPDATE ON ledger_journal_entries
    FOR EACH ROW EXECUTE FUNCTION ledger_validate_entry_before_post();

CREATE FUNCTION ledger_assert_balanced() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    target_entry UUID;
    current_status VARCHAR(16);
    debit_total NUMERIC;
    credit_total NUMERIC;
    lines_count BIGINT;
BEGIN
    IF TG_TABLE_NAME = 'ledger_journal_entries' THEN
        target_entry := NEW.entry_id;
    ELSIF TG_OP = 'DELETE' THEN
        target_entry := OLD.entry_id;
    ELSE
        target_entry := NEW.entry_id;
    END IF;

    SELECT status INTO current_status FROM ledger_journal_entries WHERE entry_id = target_entry;
    IF NOT FOUND OR current_status NOT IN ('POSTED', 'REVERSED') THEN
        RETURN NULL;
    END IF;

    SELECT COUNT(*),
           COALESCE(SUM(amount) FILTER (WHERE side = 'DEBIT'), 0),
           COALESCE(SUM(amount) FILTER (WHERE side = 'CREDIT'), 0)
      INTO lines_count, debit_total, credit_total
      FROM ledger_journal_lines WHERE entry_id = target_entry;
    IF lines_count < 2 OR debit_total <= 0 OR credit_total <= 0 OR debit_total <> credit_total THEN
        RAISE EXCEPTION 'A posted ledger entry must balance exactly' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER ledger_entries_balance_check
    AFTER INSERT OR UPDATE ON ledger_journal_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_assert_balanced();
CREATE CONSTRAINT TRIGGER ledger_lines_balance_check
    AFTER INSERT OR UPDATE OR DELETE ON ledger_journal_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_assert_balanced();

CREATE FUNCTION ledger_idempotency_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.entry_id IS NULL AND NEW.entry_id IS NOT NULL
        AND NEW.idempotency_key_hash IS NOT DISTINCT FROM OLD.idempotency_key_hash
        AND NEW.request_hash IS NOT DISTINCT FROM OLD.request_hash
        AND NEW.claimed_at IS NOT DISTINCT FROM OLD.claimed_at THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Ledger idempotency claims are immutable' USING ERRCODE = '55000';
END;
$$;

CREATE FUNCTION ledger_idempotency_link_check() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    linked_entry UUID;
BEGIN
    SELECT entry_id INTO linked_entry FROM ledger_idempotency_requests
    WHERE idempotency_key_hash = NEW.idempotency_key_hash;
    IF NOT FOUND OR linked_entry IS NULL THEN
        RAISE EXCEPTION 'A ledger idempotency claim must reference its committed entry' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER ledger_idempotency_guard_update_delete
    BEFORE UPDATE OR DELETE ON ledger_idempotency_requests
    FOR EACH ROW EXECUTE FUNCTION ledger_idempotency_guard();
CREATE TRIGGER ledger_idempotency_reject_truncate
    BEFORE TRUNCATE ON ledger_idempotency_requests
    FOR EACH STATEMENT EXECUTE FUNCTION ledger_reject_truncate();
CREATE CONSTRAINT TRIGGER ledger_idempotency_link_required
    AFTER INSERT OR UPDATE ON ledger_idempotency_requests
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_idempotency_link_check();

INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:ledger:currency:policy:manage')::uuid, 'ledger:currency:policy:manage'),
    (md5('permission:ledger:accounts:manage')::uuid, 'ledger:accounts:manage'),
    (md5('permission:ledger:accounts:read')::uuid, 'ledger:accounts:read'),
    (md5('permission:ledger:entries:create')::uuid, 'ledger:entries:create'),
    (md5('permission:ledger:entries:read')::uuid, 'ledger:entries:read'),
    (md5('permission:ledger:entries:post')::uuid, 'ledger:entries:post'),
    (md5('permission:ledger:entries:reverse')::uuid, 'ledger:entries:reverse')
ON CONFLICT (code) DO NOTHING;
