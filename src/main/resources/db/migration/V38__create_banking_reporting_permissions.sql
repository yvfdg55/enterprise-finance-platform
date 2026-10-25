INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:reports:banking:read')::uuid, 'reports:banking:read'),
    (md5('permission:reports:banking:export')::uuid, 'reports:banking:export')
ON CONFLICT (code) DO NOTHING;
