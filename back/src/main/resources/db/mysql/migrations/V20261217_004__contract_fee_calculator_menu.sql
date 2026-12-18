INSERT INTO sys_module (module_id, tenant_id, parent_id, module_name, route_name, path, component, icon, module_sort, hidden, perms, has_flow, no_cache, status)
SELECT 341206, 1, 340310, '合同费用测算', 'ContractFeeCalculator', 'contracts/fee-calculator', 'eos/crm/contract/feeCalculator/index', 'iconfont-yusuan', 4, 0, 'crm:contract:list', 0, 1, '0'
WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341206);

INSERT INTO sys_role_module (role_id, module_id)
SELECT 1, 341206 WHERE NOT EXISTS (SELECT 1 FROM sys_role_module WHERE role_id=1 AND module_id=341206);

INSERT INTO sys_role_module (role_id, module_id)
SELECT DISTINCT source.role_id, 341206
FROM sys_role_module source
WHERE source.module_id=341201
  AND NOT EXISTS (SELECT 1 FROM sys_role_module target WHERE target.role_id=source.role_id AND target.module_id=341206);
