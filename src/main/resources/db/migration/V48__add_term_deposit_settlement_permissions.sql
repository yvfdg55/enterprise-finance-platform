INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:deposits:settle:own')::uuid, 'deposits:settle:own'),
    (md5('permission:deposits:settle:any')::uuid, 'deposits:settle:any')
ON CONFLICT (code) DO NOTHING;
