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
