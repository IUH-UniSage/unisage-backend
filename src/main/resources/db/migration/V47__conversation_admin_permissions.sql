-- Admin page "Quản lý hội thoại" (/admin/conversations/**). DataInitializer skips itself on an
-- initialised database, so seed the permissions here (idempotent, by name) and grant
-- CONVERSATION_ADMIN_ALL to SUPER_ADMIN, as V40 does for backups.
INSERT INTO public.permissions (id, created_at, is_active, name, path, method, resource_type, description)
SELECT gen_random_uuid(), now(), true, v.name, v.path, v.method, 'CONVERSATION', v.description
FROM (VALUES
    ('CONVERSATION_ADMIN_ALL',  '/admin/conversations/**', 'ALL', 'Toàn quyền quản lý hội thoại của người dùng'),
    ('CONVERSATION_ADMIN_READ', '/admin/conversations/**', 'GET', 'Xem hội thoại của người dùng')
) AS v(name, path, method, description)
WHERE NOT EXISTS (SELECT 1 FROM public.permissions p WHERE p.name = v.name);

INSERT INTO public.role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM public.roles r, public.permissions p
WHERE r.name = 'SUPER_ADMIN' AND p.name = 'CONVERSATION_ADMIN_ALL'
ON CONFLICT DO NOTHING;
