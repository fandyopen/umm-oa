SET @statement_column_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='status');
SET @statement_ddl = IF(@statement_column_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''active''','SELECT 1');
PREPARE statement_stmt FROM @statement_ddl;
EXECUTE statement_stmt;
DEALLOCATE PREPARE statement_stmt;
SET @statement_column_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='revision');
SET @statement_ddl = IF(@statement_column_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN revision INT NOT NULL DEFAULT 0','SELECT 1');
PREPARE statement_stmt FROM @statement_ddl;
EXECUTE statement_stmt;
DEALLOCATE PREPARE statement_stmt;

INSERT INTO sys_role_module(role_id,module_id)
SELECT source.role_id,341411 FROM sys_role_module source
WHERE source.module_id=341400 AND NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341411)
AND NOT EXISTS(SELECT 1 FROM sys_role_module target WHERE target.role_id=source.role_id AND target.module_id=341411);
INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341411,1,341400,'客户账单','FinanceStatements','statements','eos/crm/finance/statements','iconfont-caiwuguanli',1,0,'finance:ledger:list',0,0,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341411);
