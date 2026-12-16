SET @billing_mode_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'oa_crm_contract'
      AND column_name = 'billing_mode'
);
SET @billing_mode_ddl = IF(
    @billing_mode_exists = 0,
    'ALTER TABLE oa_crm_contract ADD COLUMN billing_mode VARCHAR(16) NOT NULL DEFAULT ''fixed''',
    'SELECT 1'
);
PREPARE billing_mode_statement FROM @billing_mode_ddl;
EXECUTE billing_mode_statement;
DEALLOCATE PREPARE billing_mode_statement;

CREATE TABLE IF NOT EXISTS oa_crm_contract_monthly_settlement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_id BIGINT NOT NULL,
    service_month CHAR(7) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    due_date DATE NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_contract_service_month (contract_id, service_month),
    FOREIGN KEY (contract_id) REFERENCES oa_crm_contract(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
