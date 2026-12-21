UPDATE sys_module
SET parent_id=341800,module_name='我的项目',route_name='DeliveryMyProjects',path='my-projects',
    component='eos/recruitment/myProjects/index',module_sort=2,hidden=0,status='0'
WHERE module_id=341305;

UPDATE sys_module
SET module_name='个人经营看板',module_sort=1,hidden=0,status='0'
WHERE module_id=341804 AND parent_id=341800;

INSERT INTO sys_role_module(role_id,module_id)
SELECT DISTINCT rm.role_id,341305
FROM sys_role_module rm JOIN sys_role r ON r.role_id=rm.role_id
WHERE rm.module_id IN (340352,341201) AND r.status='0' AND r.del_flag='0'
  AND NOT EXISTS(SELECT 1 FROM sys_role_module x WHERE x.role_id=rm.role_id AND x.module_id=341305);
