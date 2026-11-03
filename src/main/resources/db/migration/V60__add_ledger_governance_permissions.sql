INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:ledger:currency:reference:propose')::uuid, 'ledger:currency:reference:propose'),
    (md5('permission:ledger:currency:reference:approve')::uuid, 'ledger:currency:reference:approve'),
    (md5('permission:ledger:chart:release:propose')::uuid, 'ledger:chart:release:propose'),
    (md5('permission:ledger:chart:release:approve')::uuid, 'ledger:chart:release:approve')
ON CONFLICT (code) DO NOTHING;
