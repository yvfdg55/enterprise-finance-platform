-- Retire the V53 arithmetic example without rewriting the already-published migration or deleting history.
-- Existing offers/contracts retain their immutable product-version snapshot; no new offer can select it.
ALTER TABLE loan_demo_products DISABLE TRIGGER loan_demo_products_immutable;

UPDATE loan_demo_products
SET active = FALSE
WHERE product_code = 'DEMO_USD_FIXED_V1'
  AND version_no = 1
  AND active = TRUE;

ALTER TABLE loan_demo_products ENABLE TRIGGER loan_demo_products_immutable;
