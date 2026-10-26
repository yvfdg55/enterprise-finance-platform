INSERT INTO identity_permissions(id, code)
VALUES (md5('permission:payments:outbox:process')::uuid, 'payments:outbox:process')
ON CONFLICT (code) DO NOTHING;
