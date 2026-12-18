CREATE TABLE IF NOT EXISTS oa_crm_contract (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    customer_id BIGINT NOT NULL,
    opportunity_id BIGINT,
    parent_contract_id BIGINT,
    code VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(200) NOT NULL,
    service_type VARCHAR(64) NOT NULL,
    billing_mode VARCHAR(16) NOT NULL DEFAULT 'fixed',
    service_fee_rule VARCHAR(64),
    service_config_json TEXT,
    settlement_template VARCHAR(64),
    amount DECIMAL(18, 2) NOT NULL DEFAULT 0,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'draft',
    version_no INT NOT NULL DEFAULT 1,
    effective_version INT NOT NULL DEFAULT 0,
    revision INT NOT NULL DEFAULT 0,
    approval_user_id BIGINT,
    submit_user_id BIGINT,
    approval_comment VARCHAR(2000),
    terms_json TEXT NOT NULL,
    attachment TEXT,
    remark VARCHAR(2000),
    create_by VARCHAR(64),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME,
    FOREIGN KEY (customer_id) REFERENCES oa_merchant(id)
);
ALTER TABLE oa_crm_contract ADD COLUMN IF NOT EXISTS billing_mode VARCHAR(16) NOT NULL DEFAULT 'fixed';
ALTER TABLE oa_crm_contract ADD COLUMN IF NOT EXISTS service_fee_rule VARCHAR(64);
ALTER TABLE oa_crm_contract ADD COLUMN IF NOT EXISTS service_config_json TEXT;
ALTER TABLE oa_crm_contract ADD COLUMN IF NOT EXISTS settlement_template VARCHAR(64);

CREATE TABLE IF NOT EXISTS oa_crm_contract_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    snapshot_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    submit_user_id BIGINT NOT NULL,
    approval_user_id BIGINT NOT NULL,
    approval_comment VARCHAR(2000),
    submit_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    approval_time DATETIME,
    signed_date DATE,
    UNIQUE (contract_id, version_no),
    FOREIGN KEY (contract_id) REFERENCES oa_crm_contract(id)
);

CREATE TABLE IF NOT EXISTS oa_crm_contract_receipt (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_id BIGINT NOT NULL,
    term_key VARCHAR(64) NOT NULL,
    amount DECIMAL(18, 2) NOT NULL,
    receipt_date DATE NOT NULL,
    remark VARCHAR(1000),
    create_by VARCHAR(64),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (contract_id) REFERENCES oa_crm_contract(id)
);

CREATE TABLE IF NOT EXISTS oa_crm_contract_reminder_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_id BIGINT NOT NULL,
    task_id VARCHAR(180) NOT NULL,
    content VARCHAR(2000) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (contract_id) REFERENCES oa_crm_contract(id)
);

CREATE TABLE IF NOT EXISTS oa_crm_contract_monthly_settlement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    contract_id BIGINT NOT NULL,
    project_id BIGINT,
    term_key VARCHAR(64),
    settlement_template VARCHAR(64),
    settlement_details_json TEXT,
    service_fee_amount DECIMAL(18,2) NOT NULL DEFAULT 0,
    direct_cost_amount DECIMAL(18,2) NOT NULL DEFAULT 0,
    gross_margin DECIMAL(18,2) NOT NULL DEFAULT 0,
    invoice_type VARCHAR(32),
    tax_method VARCHAR(32),
    service_month CHAR(7) NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    due_date DATE NOT NULL,
    commissionable_amount DECIMAL(18,2) NOT NULL DEFAULT 0,
    statement_attachment TEXT,
    statement_summary VARCHAR(1000),
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    revision INT NOT NULL DEFAULT 0,
    reconciled_amount DECIMAL(18,2),
    reconciled_at DATETIME,
    reconciled_by VARCHAR(64),
    reconciliation_note VARCHAR(1000),
    create_by VARCHAR(64),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_project_service_month (project_id, service_month),
    UNIQUE KEY uk_contract_month_term (contract_id, term_key),
    FOREIGN KEY (contract_id) REFERENCES oa_crm_contract(id)
);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS statement_attachment TEXT;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS statement_summary VARCHAR(1000);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS reconciled_amount DECIMAL(18,2);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS reconciled_at DATETIME;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS reconciled_by VARCHAR(64);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS reconciliation_note VARCHAR(1000);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS commissionable_amount DECIMAL(18,2) NOT NULL DEFAULT 0;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'active';
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS revision INT NOT NULL DEFAULT 0;

ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS project_id BIGINT;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS term_key VARCHAR(64);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS settlement_template VARCHAR(64);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS settlement_details_json TEXT;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS service_fee_amount DECIMAL(18,2) NOT NULL DEFAULT 0;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS direct_cost_amount DECIMAL(18,2) NOT NULL DEFAULT 0;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS gross_margin DECIMAL(18,2) NOT NULL DEFAULT 0;
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS invoice_type VARCHAR(32);
ALTER TABLE oa_crm_contract_monthly_settlement ADD COLUMN IF NOT EXISTS tax_method VARCHAR(32);
ALTER TABLE oa_crm_contract_monthly_settlement DROP CONSTRAINT IF EXISTS uk_contract_service_month;
CREATE UNIQUE INDEX IF NOT EXISTS uk_project_service_month ON oa_crm_contract_monthly_settlement(project_id,service_month);
UPDATE oa_crm_contract_monthly_settlement SET term_key=CONCAT('month-',REPLACE(service_month,'-','')) WHERE term_key IS NULL;
