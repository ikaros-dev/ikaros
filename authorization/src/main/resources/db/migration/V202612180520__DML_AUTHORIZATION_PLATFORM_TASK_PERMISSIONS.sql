INSERT INTO permission_registry (
    permission_key, owner_subsystem, description, risk_level, minimum_svl, fresh_verification_required
)
VALUES
    ('platform.task.read', 'operations', '查看后台任务', 'LOW', 0, FALSE),
    ('platform.task.submit', 'operations', '提交受控后台任务', 'HIGH', 2, TRUE),
    ('platform.task.cancel', 'operations', '取消后台任务', 'HIGH', 2, TRUE),
    ('platform.task.retry', 'operations', '重试后台任务', 'HIGH', 2, TRUE),
    ('backup.manage', 'backup', '管理备份与恢复点', 'HIGH', 2, TRUE),
    ('storage.maintenance.manage', 'storage', '管理存储维护与 Blob 生命周期动作', 'HIGH', 2, TRUE),
    ('system.diagnostics.manage', 'operations', '管理或修复系统诊断数据', 'HIGH', 2, TRUE),
    ('integration.manage', 'integration', '重试或重放平台集成事件', 'HIGH', 2, TRUE),
    ('system.plugin.read', 'plugin', '查看插件', 'LOW', 0, FALSE),
    ('system.plugin.manage', 'plugin', '安装、升级、启停与卸载插件', 'CRITICAL', 3, TRUE)
ON CONFLICT (permission_key) DO UPDATE SET
    owner_subsystem = EXCLUDED.owner_subsystem,
    description = EXCLUDED.description,
    risk_level = EXCLUDED.risk_level,
    minimum_svl = EXCLUDED.minimum_svl,
    fresh_verification_required = EXCLUDED.fresh_verification_required,
    deprecated = FALSE,
    updated_at = CURRENT_TIMESTAMP;

INSERT INTO role_permission (role_id, permission_key, created_at)
SELECT role.id, permission.permission_key, CURRENT_TIMESTAMP
FROM platform_role role
JOIN permission_registry permission ON permission.permission_key IN (
    'platform.task.read', 'platform.task.submit', 'platform.task.cancel', 'platform.task.retry',
    'backup.manage', 'storage.maintenance.manage', 'system.diagnostics.manage', 'integration.manage',
    'system.plugin.read', 'system.plugin.manage'
)
WHERE role.role_code = 'ADMIN'
ON CONFLICT (role_id, permission_key) DO NOTHING;

INSERT INTO role_permission (role_id, permission_key, created_at)
SELECT role.id, permission.permission_key, CURRENT_TIMESTAMP
FROM platform_role role
JOIN permission_registry permission ON permission.permission_key = 'platform.task.read'
WHERE role.role_code = 'OPERATOR'
ON CONFLICT (role_id, permission_key) DO NOTHING;
