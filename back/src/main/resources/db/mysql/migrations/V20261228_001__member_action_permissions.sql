-- Keep existing delegation rules and button settings, including disabled and deleted actions.
CREATE TABLE IF NOT EXISTS sys_role_assignable_role (
    role_id BIGINT NOT NULL,
    target_role_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, target_role_id)
);

-- Define available actions only. Administrators choose the roles that receive them.
INSERT INTO sys_module_action (module_id, action_code, action_name, permission_code, config_json, builtin, status)
SELECT 340782, 'assign_roles', '分配成员角色', 'module:340782:assign_roles', '{}', 0, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module_action WHERE module_id = 340782 AND action_code = 'assign_roles');

INSERT INTO sys_module_action (module_id, action_code, action_name, permission_code, config_json, builtin, status)
SELECT 340782, 'member_delete', '删除员工', 'module:340782:member_delete', '{}', 0, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module_action WHERE module_id = 340782 AND action_code = 'member_delete');

INSERT INTO sys_module_action (module_id, action_code, action_name, permission_code, config_json, builtin, status)
SELECT 340782, 'login_manage', '开关成员账号登录', 'module:340782:login_manage', '{}', 0, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module_action WHERE module_id = 340782 AND action_code = 'login_manage');

INSERT INTO sys_module_action (module_id, action_code, action_name, permission_code, config_json, builtin, status)
SELECT 341001, 'member_delete', '删除员工', 'module:341001:member_delete', '{}', 0, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module_action WHERE module_id = 341001 AND action_code = 'member_delete');

INSERT INTO sys_module_action (module_id, action_code, action_name, permission_code, config_json, builtin, status)
SELECT 341001, 'login_manage', '开关成员账号登录', 'module:341001:login_manage', '{}', 0, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module_action WHERE module_id = 341001 AND action_code = 'login_manage');
