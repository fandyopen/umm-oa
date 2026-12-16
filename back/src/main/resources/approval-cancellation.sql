CREATE TABLE IF NOT EXISTS oa_workflow_cancellation (
    instance_id VARCHAR(128) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    operator_id BIGINT NOT NULL,
    operator_name VARCHAR(64),
    operator_type VARCHAR(24) NOT NULL,
    reason VARCHAR(2000),
    cancelled_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
