CREATE TABLE IF NOT EXISTS oa_commission_dictionary (
    rule_code VARCHAR(100) PRIMARY KEY, config_json LONGTEXT NOT NULL,
    revision INT NOT NULL DEFAULT 0, update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_commission_plan (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
    entity_type VARCHAR(16) NOT NULL, entity_id BIGINT NOT NULL, effective_month VARCHAR(7) NOT NULL,
    rule_code VARCHAR(100) NOT NULL, snapshot_json LONGTEXT NOT NULL, revision INT NOT NULL DEFAULT 0,
    create_by BIGINT NOT NULL, update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(tenant_id,entity_type,entity_id,effective_month)
);
CREATE TABLE IF NOT EXISTS oa_commission_statement_basis (
    statement_id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL, attribution_id BIGINT NOT NULL UNIQUE,
    input_json LONGTEXT NOT NULL, plan_json LONGTEXT NOT NULL, result_json LONGTEXT NOT NULL,
    revision INT NOT NULL DEFAULT 0, create_by BIGINT NOT NULL,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_commission_adjustment (
    batch_id BIGINT NOT NULL, user_id BIGINT NOT NULL, delta_amount DECIMAL(18,2) NOT NULL,
    reason VARCHAR(1000) NOT NULL, snapshot_json LONGTEXT NOT NULL,
    PRIMARY KEY(batch_id,user_id)
);

CREATE TABLE IF NOT EXISTS oa_commission_review (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL, statement_id BIGINT NOT NULL, user_id BIGINT NOT NULL, side VARCHAR(16) NOT NULL,
    cutoff_date DATE NOT NULL, status VARCHAR(16) NOT NULL,
    basis_signature VARCHAR(64) NOT NULL, source_signature VARCHAR(64) NOT NULL,
    estimated_amount DECIMAL(18,2) NOT NULL, received_amount DECIMAL(18,2) NOT NULL,
    facts_json LONGTEXT NOT NULL, reason VARCHAR(1000) NOT NULL,
    operator_id BIGINT NOT NULL, create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (tenant_id, statement_id, user_id, side, id)
);
