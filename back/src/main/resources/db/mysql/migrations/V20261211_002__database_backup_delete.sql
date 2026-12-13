INSERT INTO sys_module_action(module_id, action_code, action_name, builtin, status)
SELECT 341513, 'remove', '删除数据库备份', 0, '0'
WHERE NOT EXISTS (
    SELECT 1 FROM sys_module_action WHERE module_id = 341513 AND action_code = 'remove'
);
