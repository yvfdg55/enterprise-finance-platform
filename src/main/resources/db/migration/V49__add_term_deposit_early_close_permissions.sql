INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:deposits:close:own')::uuid, 'deposits:close:own'),
    (md5('permission:deposits:close:any')::uuid, 'deposits:close:any')
ON CONFLICT (code) DO NOTHING;
