SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='statement_attachment');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN statement_attachment TEXT NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='commissionable_amount');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN commissionable_amount DECIMAL(18,2) NOT NULL DEFAULT 0','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='statement_summary');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN statement_summary VARCHAR(1000) NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='reconciled_amount');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN reconciled_amount DECIMAL(18,2) NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='reconciled_at');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN reconciled_at DATETIME NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='reconciled_by');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN reconciled_by VARCHAR(64) NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;

SET @monthly_statement_exists = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='reconciliation_note');
SET @monthly_statement_ddl = IF(@monthly_statement_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN reconciliation_note VARCHAR(1000) NULL','SELECT 1');
PREPARE monthly_statement_stmt FROM @monthly_statement_ddl; EXECUTE monthly_statement_stmt; DEALLOCATE PREPARE monthly_statement_stmt;
