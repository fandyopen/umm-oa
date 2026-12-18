-- Upgrade the existing calculator entry; keep route and permissions.
UPDATE sys_module SET module_name='合同费用结算' WHERE module_id=341206 AND module_name='合同费用测算';
