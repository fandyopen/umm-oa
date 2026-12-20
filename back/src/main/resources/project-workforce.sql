-- Employment belongs to the company; assignment belongs to a project, independently of department.
CREATE TABLE IF NOT EXISTS oa_project_employee (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    position_name VARCHAR(200) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE,
    active_key VARCHAR(100) UNIQUE,
    revision INT NOT NULL DEFAULT 0,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id),
    FOREIGN KEY(user_id) REFERENCES sys_user(user_id)
);
CREATE TABLE IF NOT EXISTS oa_project_service_form (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    service_month VARCHAR(7) NOT NULL,
    settlement_template VARCHAR(64) NOT NULL,
    contract_version INT NOT NULL,
    details_json TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    handler_user_id BIGINT,
    payroll_id BIGINT UNIQUE,
    statement_id BIGINT UNIQUE,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id),
    FOREIGN KEY(payroll_id) REFERENCES oa_hr_payroll(id),
    FOREIGN KEY(statement_id) REFERENCES oa_crm_contract_monthly_settlement(id),
    UNIQUE(project_id,service_month)
);
-- Initial grants only; future edits in module management remain authoritative.
INSERT INTO sys_role_module_action(role_id,module_id,action_code)
SELECT DISTINCT a.role_id,341802,'workforce' FROM sys_role_module_action a
WHERE a.module_id=341802 AND a.action_code='edit'
AND NOT EXISTS(SELECT 1 FROM sys_role_module_action b WHERE b.role_id=a.role_id AND b.module_id=341802 AND b.action_code='workforce')
AND NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='workforce');
INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,status)
SELECT 341802,'workforce','管理项目员工','delivery:project:workforce','','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='workforce');
-- One-time default department; deleting it later must not recreate it on restart.
INSERT INTO sys_dept(tenant_id,parent_id,ancestors,dept_name,dept_type,order_num,status,del_flag)
SELECT 1,322,'0,322','项目外包员工','outsourced',100,'0','0'
WHERE NOT EXISTS(SELECT 1 FROM sys_permission_migration WHERE migration_key='project_workforce_default_dept_v1')
AND NOT EXISTS(SELECT 1 FROM sys_dept WHERE tenant_id=1 AND dept_type='outsourced' AND del_flag='0' AND status='0')
AND NOT EXISTS(SELECT 1 FROM sys_dept WHERE tenant_id=1 AND dept_name='项目外包员工' AND del_flag='0');
INSERT INTO sys_permission_migration(migration_key)
SELECT 'project_workforce_default_dept_v1' WHERE NOT EXISTS(SELECT 1 FROM sys_permission_migration WHERE migration_key='project_workforce_default_dept_v1');
