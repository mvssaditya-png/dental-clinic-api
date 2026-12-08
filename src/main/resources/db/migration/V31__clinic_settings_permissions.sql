-- Administrative configuration access is independent from appointment discovery.
INSERT INTO permission(permission_code,permission_name,module,description)
VALUES ('CLINIC_SETTINGS_VIEW','View Clinic Settings','ADMIN','Read administrative working hours and closures')
ON CONFLICT (permission_code) DO NOTHING;

DELETE FROM role_permission rp USING role r, permission p
WHERE rp.role_id=r.id AND rp.permission_id=p.id
AND p.permission_code IN ('CLINIC_SETTINGS_VIEW','CLINIC_SETTINGS_MANAGE')
AND r.role_code NOT IN ('SUPER_ADMIN','ADMIN');

INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p
WHERE r.role_code IN ('SUPER_ADMIN','ADMIN')
AND p.permission_code IN ('CLINIC_SETTINGS_VIEW','CLINIC_SETTINGS_MANAGE')
ON CONFLICT DO NOTHING;
