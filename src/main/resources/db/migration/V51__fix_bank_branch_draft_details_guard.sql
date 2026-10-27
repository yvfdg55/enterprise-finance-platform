CREATE OR REPLACE FUNCTION bank_branch_status_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.branch_id IS DISTINCT FROM OLD.branch_id
       OR NEW.branch_code IS DISTINCT FROM OLD.branch_code
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Bank branch identity fields are immutable except for approved lifecycle transitions'
            USING ERRCODE = '55000';
    END IF;

    IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
        IF OLD.status <> 'DRAFT'
           AND (NEW.name_en IS DISTINCT FROM OLD.name_en
             OR NEW.name_ar IS DISTINCT FROM OLD.name_ar
             OR NEW.region_en IS DISTINCT FROM OLD.region_en
             OR NEW.region_ar IS DISTINCT FROM OLD.region_ar) THEN
            RAISE EXCEPTION 'Bank branch details are immutable after activation'
                USING ERRCODE = '55000';
        END IF;
        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    IF NEW.name_en IS DISTINCT FROM OLD.name_en
       OR NEW.name_ar IS DISTINCT FROM OLD.name_ar
       OR NEW.region_en IS DISTINCT FROM OLD.region_en
       OR NEW.region_ar IS DISTINCT FROM OLD.region_ar THEN
        RAISE EXCEPTION 'Bank branch details cannot change during a lifecycle transition'
            USING ERRCODE = '55000';
    END IF;

    IF NOT ((OLD.status = 'DRAFT' AND NEW.status = 'ACTIVE')
        OR (OLD.status = 'ACTIVE' AND NEW.status IN ('SUSPENDED', 'CLOSED'))
        OR (OLD.status = 'SUSPENDED' AND NEW.status IN ('ACTIVE', 'CLOSED'))) THEN
        RAISE EXCEPTION 'Bank branch status transition is not permitted'
            USING ERRCODE = '23514';
    END IF;

    NEW.updated_at := CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;
***
