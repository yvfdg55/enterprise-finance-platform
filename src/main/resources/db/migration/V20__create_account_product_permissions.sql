INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:products:create')::uuid, 'accounts:products:create'),
    (md5('permission:accounts:products:read')::uuid, 'accounts:products:read'),
    (md5('permission:accounts:products:update')::uuid, 'accounts:products:update'),
    (md5('permission:accounts:products:activate')::uuid, 'accounts:products:activate'),
    (md5('permission:accounts:products:suspend')::uuid, 'accounts:products:suspend')
ON CONFLICT (code) DO NOTHING;
