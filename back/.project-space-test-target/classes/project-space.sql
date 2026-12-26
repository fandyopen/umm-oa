CREATE TABLE IF NOT EXISTS oa_project_handover (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NULL,
    contract_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL DEFAULT '',
    version_no INT NOT NULL,
    data_json LONGTEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    submit_by BIGINT,
    submit_time DATETIME,
    confirmed_by BIGINT,
    confirmed_time DATETIME,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(project_id,version_no),
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE,
    FOREIGN KEY(contract_id) REFERENCES oa_crm_contract(id)
);
CREATE TABLE IF NOT EXISTS oa_project_space_file (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_url VARCHAR(1000) NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS oa_project_payroll_source (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    service_month VARCHAR(7) NOT NULL,
    details_json TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    revision INT NOT NULL DEFAULT 0,
    payroll_id BIGINT UNIQUE,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    submit_time DATETIME,
    UNIQUE(project_id,service_month),
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE,
    FOREIGN KEY(payroll_id) REFERENCES oa_hr_payroll(id)
);
