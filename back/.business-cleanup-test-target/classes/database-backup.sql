INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341513,1,341510,'数据库备份与恢复','DatabaseBackup','databaseBackup','system/databaseBackup/index','iconfont-mokuai',3,0,'system:databaseBackup:list',0,1,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341513);

INSERT INTO sys_module_action(module_id,action_code,action_name,builtin,status)
SELECT 341513,'access','访问数据库备份',0,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341513 AND action_code='access');
INSERT INTO sys_module_action(module_id,action_code,action_name,builtin,status)
SELECT 341513,'backup','创建数据库备份',0,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341513 AND action_code='backup');
INSERT INTO sys_module_action(module_id,action_code,action_name,builtin,status)
SELECT 341513,'restore','恢复数据库备份',0,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341513 AND action_code='restore');
INSERT INTO sys_module_action(module_id,action_code,action_name,builtin,status)
SELECT 341513,'remove','删除数据库备份',0,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341513 AND action_code='remove');
