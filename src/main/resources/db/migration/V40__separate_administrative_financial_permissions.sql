INSERT INTO identity_permissions(id, code) VALUES
    (md5('permission:accounts:products:limits:update')::uuid, 'accounts:products:limits:update'),
    (md5('permission:accounts:products:channel-limits:update')::uuid, 'accounts:products:channel-limits:update'),
    (md5('permission:operations:eod:execute')::uuid, 'operations:eod:execute')
ON CONFLICT (code) DO NOTHING;
