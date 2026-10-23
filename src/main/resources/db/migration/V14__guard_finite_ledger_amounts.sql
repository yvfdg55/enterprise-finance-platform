-- V13 uses unconstrained NUMERIC. PostgreSQL NUMERIC accepts NaN and infinities;
-- the upper finite bound excludes all three special values and caps precision to 30 integer + 8 fractional digits.
-- Add a new constraint so already-applied V13 remains immutable. Invalid existing data fails migration rather than being rounded.
ALTER TABLE ledger_journal_lines
    ADD CONSTRAINT ledger_lines_amount_finite_and_bounded
    CHECK (
        amount > 0
        AND amount < 1000000000000000000000000000000::NUMERIC
        AND amount = round(amount, 8)
    );
