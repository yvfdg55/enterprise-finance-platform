-- Keep the database recovery guard aligned with FinancialOperationService.sameRequest.
-- V17 remains immutable; this migration adds the missing reference and funding checks.
CREATE FUNCTION transaction_engine_recovery_equivalence_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.recovery_of_operation_id IS NULL THEN
        RETURN NEW;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM transaction_engine_operations parent
        WHERE parent.operation_id = NEW.recovery_of_operation_id
          AND parent.status = 'FAILED'
          AND parent.operation_type = NEW.operation_type
          AND parent.source_type = NEW.source_type
          AND parent.source_id = NEW.source_id
          AND parent.reference_type IS NOT DISTINCT FROM NEW.reference_type
          AND parent.reference_id IS NOT DISTINCT FROM NEW.reference_id
          AND parent.customer_account_id = NEW.customer_account_id
          AND parent.amount = NEW.amount
          AND parent.currency_code = NEW.currency_code
          AND parent.requires_available_funds = NEW.requires_available_funds
          AND parent.request_fingerprint = NEW.request_fingerprint
          AND parent.channel_code = NEW.channel_code
    ) THEN
        RAISE EXCEPTION 'Recovery must reference an equivalent failed operation' USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER transaction_engine_recovery_equivalence_guard_trigger
    BEFORE INSERT ON transaction_engine_operations
    FOR EACH ROW EXECUTE FUNCTION transaction_engine_recovery_equivalence_guard();
