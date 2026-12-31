-- Existing MySQL 8 databases: personnel, attendance and payroll upgrade; preserves business data.
-- Personnel extension: additive and restart-safe; never infer employment dates from account creation.
CREATE TABLE IF NOT EXISTS oa_hr_employee (
    user_id BIGINT PRIMARY KEY,
    employee_no VARCHAR(64) NOT NULL UNIQUE,
    dingtalk_user_id VARCHAR(128) UNIQUE,
    entry_date DATE,
    regular_date DATE,
    exit_date DATE,
    employment_status VARCHAR(32) NOT NULL DEFAULT 'active',
    employment_type VARCHAR(64),
    work_province VARCHAR(64) NOT NULL DEFAULT '广东省',
    work_city VARCHAR(64) NOT NULL DEFAULT '广州市',
    emergency_contact VARCHAR(100),
    emergency_phone VARCHAR(32),
    contract_start DATE,
    contract_end DATE,
    account_name VARCHAR(100),
    bank_name VARCHAR(200),
    bank_account VARCHAR(100),
    revision INT NOT NULL DEFAULT 0,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO oa_hr_employee (user_id, employee_no, employment_status)
SELECT user_id, CONCAT('EMP', user_id), CASE WHEN del_flag = '2' THEN 'departed' ELSE 'active' END
FROM sys_user u WHERE del_flag IN ('0','2') AND u.user_id<>1
AND NOT EXISTS (SELECT 1 FROM sys_admin_identity a WHERE a.user_name=u.user_name)
AND NOT EXISTS (SELECT 1 FROM oa_hr_employee e WHERE e.user_id = u.user_id);

CREATE TABLE IF NOT EXISTS oa_hr_employment_period (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    entry_date DATE NOT NULL,
    exit_date DATE,
    UNIQUE (user_id, entry_date)
);
INSERT INTO oa_hr_employment_period(user_id,entry_date,exit_date)
SELECT user_id,entry_date,exit_date FROM oa_hr_employee e WHERE e.entry_date IS NOT NULL
AND NOT EXISTS (SELECT 1 FROM oa_hr_employment_period p WHERE p.user_id=e.user_id AND p.entry_date=e.entry_date);

CREATE TABLE IF NOT EXISTS oa_hr_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    effective_date DATE NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    before_json TEXT,
    after_json TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'effective',
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_hr_salary (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    effective_date DATE NOT NULL,
    pay_type VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    base_amount DECIMAL(18,2) NOT NULL,
    allowance DECIMAL(18,2) NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, effective_date)
);
-- Keep the approved salary available while a correction is drafted, reviewed or rejected.
CREATE TABLE IF NOT EXISTS oa_hr_salary_effective (
    salary_id BIGINT PRIMARY KEY,
    snapshot_json TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS oa_hr_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT,
    payroll_id BIGINT,
    file_name VARCHAR(255) NOT NULL,
    content_base64 MEDIUMTEXT NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_hr_attendance_batch (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    period VARCHAR(7) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    file_id BIGINT NOT NULL,
    source_hash VARCHAR(64) NOT NULL,
    revision INT NOT NULL DEFAULT 0,
    confirmed_by BIGINT,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (period, kind, source_hash)
);
CREATE TABLE IF NOT EXISTS oa_hr_attendance_row (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    work_date DATE,
    data_json TEXT NOT NULL
);
-- Immutable company calculation rules; batches keep independent snapshots in rules_json.
CREATE TABLE IF NOT EXISTS oa_hr_payroll_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    name VARCHAR(100) NOT NULL,
    effective_month VARCHAR(7) NOT NULL,
    rules_json TEXT NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (tenant_id, version_no)
);

CREATE TABLE IF NOT EXISTS oa_hr_payroll (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    period VARCHAR(7) NOT NULL,
    batch_type VARCHAR(16) NOT NULL,
    regular_key VARCHAR(7) UNIQUE,
    attendance_id BIGINT,
    rules_json TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'draft',
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    published INT NOT NULL DEFAULT 0,
    reason VARCHAR(1000),
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_hr_payroll_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    payroll_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    snapshot_json TEXT NOT NULL,
    verified INT NOT NULL DEFAULT 0,
    base_amount DECIMAL(18,2) NOT NULL,
    allowance DECIMAL(18,2) NOT NULL,
    overtime DECIMAL(18,2) NOT NULL DEFAULT 0,
    bonus DECIMAL(18,2) NOT NULL DEFAULT 0,
    commission DECIMAL(18,2) NOT NULL DEFAULT 0,
    adjustment DECIMAL(18,2) NOT NULL DEFAULT 0,
    deduction DECIMAL(18,2) NOT NULL DEFAULT 0,
    tax DECIMAL(18,2) NOT NULL DEFAULT 0,
    tax_entered INT NOT NULL DEFAULT 0,
    tax_reason VARCHAR(1000),
    tax_operator_id BIGINT,
    tax_update_time DATETIME,
    contribution DECIMAL(18,2) NOT NULL DEFAULT 0,
    gross_amount DECIMAL(18,2) NOT NULL,
    net_amount DECIMAL(18,2) NOT NULL,
    reason VARCHAR(1000),
    UNIQUE (payroll_id, user_id)
);
CREATE TABLE IF NOT EXISTS oa_hr_payment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    item_id BIGINT NOT NULL,
    request_token VARCHAR(64) NOT NULL UNIQUE,
    amount DECIMAL(18,2) NOT NULL,
    payment_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL,
    reference_no VARCHAR(128) NOT NULL,
    success_reference VARCHAR(128) UNIQUE,
    attachment_id BIGINT,
    reason VARCHAR(1000),
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_hr_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    entity_type VARCHAR(24) NOT NULL,
    entity_id BIGINT NOT NULL,
    user_id BIGINT,
    action VARCHAR(64) NOT NULL,
    detail_json LONGTEXT,
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS oa_hr_handover (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    business_type VARCHAR(32) NOT NULL,
    business_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'todo',
    target_user_id BIGINT,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, business_type, business_id)
);

-- A single payroll audit entry retains every employee's previous payslip.
SET @hr_history_ddl = COALESCE((
    SELECT CONCAT('ALTER TABLE oa_hr_history MODIFY COLUMN detail_json LONGTEXT CHARACTER SET ',
                  character_set_name, ' COLLATE ', collation_name,
                  IF(is_nullable='YES', ' NULL', ' NOT NULL'))
    FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='oa_hr_history' AND column_name='detail_json'
      AND data_type IN ('tinytext', 'text', 'mediumtext')
), 'SELECT 1');
PREPARE hr_history_stmt FROM @hr_history_ddl;
EXECUTE hr_history_stmt;
DEALLOCATE PREPARE hr_history_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_employee ADD COLUMN work_province VARCHAR(64) NOT NULL DEFAULT ''广东省''','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_employee' AND column_name='work_province');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_employee ADD COLUMN work_city VARCHAR(64) NOT NULL DEFAULT ''广州市''','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_employee' AND column_name='work_city');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_payroll_item ADD COLUMN tax_entered INT NOT NULL DEFAULT 0','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_payroll_item' AND column_name='tax_entered');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_payroll_item ADD COLUMN tax_reason VARCHAR(1000)','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_payroll_item' AND column_name='tax_reason');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_payroll_item ADD COLUMN tax_operator_id BIGINT','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_payroll_item' AND column_name='tax_operator_id');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
SET @hr_sql = (SELECT IF(COUNT(*)=0,'ALTER TABLE oa_hr_payroll_item ADD COLUMN tax_update_time DATETIME','SELECT 1') FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='oa_hr_payroll_item' AND column_name='tax_update_time');
PREPARE hr_stmt FROM @hr_sql;
EXECUTE hr_stmt;
DEALLOCATE PREPARE hr_stmt;
CREATE TABLE IF NOT EXISTS oa_hr_upgrade (upgrade_key VARCHAR(100) PRIMARY KEY);
UPDATE oa_hr_payroll_item SET tax_entered=1,tax_reason='升级前已核对或已冻结的历史个税'
WHERE tax_entered=0 AND (tax<>0 OR verified=1 OR payroll_id IN (SELECT id FROM oa_hr_payroll WHERE status IN ('approving','approved')))
AND NOT EXISTS (SELECT 1 FROM oa_hr_upgrade WHERE upgrade_key='manual_tax_v1');
INSERT INTO oa_hr_upgrade(upgrade_key) SELECT 'manual_tax_v1' WHERE NOT EXISTS (SELECT 1 FROM oa_hr_upgrade WHERE upgrade_key='manual_tax_v1');

-- Personnel menus: create once; preserve subsequent permission edits.
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341002 FROM (SELECT role_id FROM sys_role WHERE role_id=19) grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341002) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341002);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341002,1,341000,'员工档案','HrEmployees','employees','enterprise/hr/employees','iconfont-tuandui4',2,0,'hr:employee:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341002);
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341003 FROM (SELECT role_id FROM sys_role WHERE role_id=19) grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341003) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341003);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341003,1,341000,'人事异动','HrChanges','changes','enterprise/hr/changes','iconfont-tuandui4',3,0,'hr:change:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341003);
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341004 FROM (SELECT role_id FROM sys_role WHERE role_id=19) grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341004) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341004);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341004,1,341000,'考勤管理','HrAttendance','attendance','enterprise/hr/attendance','iconfont-tuandui4',4,0,'hr:attendance:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341004);
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341005 FROM (SELECT role_id FROM sys_role WHERE role_id=19) grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341005) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341005);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341005,1,341000,'工资管理','HrPayroll','payroll','enterprise/hr/payroll','iconfont-tuandui4',5,0,'hr:payroll:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341005);
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341006 FROM (SELECT role_id FROM sys_role WHERE status='0') grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341006) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341006);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341006,1,341000,'我的考勤与工资','HrSelf','self','enterprise/hr/self','iconfont-tuandui4',6,0,'hr:self:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341006);
INSERT INTO sys_role_module (role_id,module_id) SELECT grants.role_id,341409 FROM (SELECT role_id FROM sys_role_module WHERE module_id=341400) grants WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341409) AND NOT EXISTS (SELECT 1 FROM sys_role_module current_grant WHERE current_grant.role_id=grants.role_id AND current_grant.module_id=341409);
INSERT INTO sys_module (module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341409,1,341400,'工资发放','FinancePayroll','payroll','eos/crm/finance/payroll','iconfont-tuandui4',9,0,'finance:payroll:list',0,0,'0' WHERE NOT EXISTS (SELECT 1 FROM sys_module WHERE module_id=341409);

