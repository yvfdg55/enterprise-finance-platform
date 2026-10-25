INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:reconciliation:read')::uuid, 'reconciliation:read')
ON CONFLICT (code) DO NOTHING;
