SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract' AND column_name='service_config_json')=0,'ALTER TABLE oa_crm_contract ADD COLUMN service_config_json TEXT NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract' AND column_name='settlement_template')=0,'ALTER TABLE oa_crm_contract ADD COLUMN settlement_template VARCHAR(64) NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='project_id')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN project_id BIGINT NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='term_key')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN term_key VARCHAR(64) NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='settlement_template')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN settlement_template VARCHAR(64) NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='settlement_details_json')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN settlement_details_json LONGTEXT NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='service_fee_amount')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN service_fee_amount DECIMAL(18,2) NOT NULL DEFAULT 0','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='direct_cost_amount')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN direct_cost_amount DECIMAL(18,2) NOT NULL DEFAULT 0','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='gross_margin')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN gross_margin DECIMAL(18,2) NOT NULL DEFAULT 0','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='invoice_type')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN invoice_type VARCHAR(32) NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND column_name='tax_method')=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN tax_method VARCHAR(32) NULL','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;

SET @index_exists=(SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND index_name='uk_contract_service_month');
SET @contract_index_exists=(SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND index_name='idx_monthly_contract_id');
SET @statement=IF(@contract_index_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD INDEX idx_monthly_contract_id(contract_id)','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @statement=IF(@index_exists>0,'ALTER TABLE oa_crm_contract_monthly_settlement DROP INDEX uk_contract_service_month','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
SET @index_exists=(SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND index_name='uk_project_service_month');
SET @statement=IF(@index_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD UNIQUE KEY uk_project_service_month(project_id,service_month)','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;
UPDATE oa_crm_contract_monthly_settlement SET term_key=CONCAT('month-',REPLACE(service_month,'-','')) WHERE term_key IS NULL OR term_key='';
SET @index_exists=(SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='oa_crm_contract_monthly_settlement' AND index_name='uk_contract_month_term');
SET @statement=IF(@index_exists=0,'ALTER TABLE oa_crm_contract_monthly_settlement ADD UNIQUE KEY uk_contract_month_term(contract_id,term_key)','SELECT 1');
PREPARE s FROM @statement; EXECUTE s; DEALLOCATE PREPARE s;

INSERT INTO sys_dict_type(dict_name,dict_type,status,remark)
SELECT '月度结算模板','crm_monthly_settlement_template','0','可按客户结算单样式扩展模板名称；稳定 code 决定计算规则'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_type WHERE dict_type='crm_monthly_settlement_template');
INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status)
SELECT 1,'代付费用＋服务费比例','payroll_service_fee_percentage','crm_monthly_settlement_template','','default','N','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='crm_monthly_settlement_template' AND dict_value='payroll_service_fee_percentage');
INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status)
SELECT 2,'单价×实际工作量','unit_price_quantity','crm_monthly_settlement_template','','default','N','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='crm_monthly_settlement_template' AND dict_value='unit_price_quantity');
INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status)
SELECT 3,'人员／验收固定金额','person_acceptance_amount','crm_monthly_settlement_template','','default','N','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='crm_monthly_settlement_template' AND dict_value='person_acceptance_amount');

INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status)
SELECT service_type.dict_sort,service_type.dict_label,service_type.dict_value,'crm_contract_service_type','','default','N','0'
FROM (
 SELECT 4 dict_sort,'半风险劳务派遣（存量人员代管）' dict_label,'partial_risk_dispatch_existing' dict_value UNION ALL
 SELECT 5,'全风险劳务派遣（存量人员代管）','full_risk_dispatch_existing' UNION ALL
 SELECT 6,'纯代发薪资','payroll_only' UNION ALL
 SELECT 7,'纯代缴社保','social_insurance_only' UNION ALL
 SELECT 8,'代发薪资＋代缴社保','payroll_and_social' UNION ALL
 SELECT 9,'劳务外包','labor_outsourcing' UNION ALL
 SELECT 10,'业务外包','business_outsourcing' UNION ALL
 SELECT 11,'劳务派遣（招聘交付）','labor_dispatch_recruitment' UNION ALL
 SELECT 12,'灵活用工','flexible_employment' UNION ALL
 SELECT 13,'纯代理招聘','pure_recruitment_agency'
) service_type
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data d WHERE d.dict_type='crm_contract_service_type' AND d.dict_value=service_type.dict_value);
