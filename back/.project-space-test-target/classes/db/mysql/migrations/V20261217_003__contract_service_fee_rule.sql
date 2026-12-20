SET @service_fee_rule_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract' AND column_name='service_fee_rule');
SET @service_fee_rule_ddl = IF(@service_fee_rule_exists=0,'ALTER TABLE oa_crm_contract ADD COLUMN service_fee_rule VARCHAR(64) NULL','SELECT 1');
PREPARE service_fee_rule_statement FROM @service_fee_rule_ddl;
EXECUTE service_fee_rule_statement;
DEALLOCATE PREPARE service_fee_rule_statement;
