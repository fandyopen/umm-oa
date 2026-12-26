-- Project delivery uses existing recruitment facts; never creates duplicate applications.
CREATE TABLE IF NOT EXISTS oa_delivery_project (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    customer_id BIGINT NOT NULL,
    contract_id BIGINT NOT NULL,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(200) NOT NULL,
    manager_user_id BIGINT,
    status VARCHAR(32) NOT NULL DEFAULT 'unassigned',
    previous_status VARCHAR(32),
    target_date DATE NOT NULL,
    requirements VARCHAR(4000),
    service_settings_json LONGTEXT,
    service_settings_version INT NOT NULL DEFAULT 0,
    revision INT NOT NULL DEFAULT 0,
    workflow_request_id BIGINT,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(customer_id) REFERENCES oa_merchant(id),
    FOREIGN KEY(contract_id) REFERENCES oa_crm_contract(id)
);
ALTER TABLE oa_delivery_project ALTER COLUMN manager_user_id DROP NOT NULL;
CREATE TABLE IF NOT EXISTS oa_delivery_project_member (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    member_role VARCHAR(24) NOT NULL,
    accepted_at DATETIME,
    UNIQUE(project_id,user_id),
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id)
);
CREATE TABLE IF NOT EXISTS oa_delivery_project_job (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    job_id BIGINT NOT NULL UNIQUE,
    custom_assignment INT NOT NULL DEFAULT 0,
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id),
    FOREIGN KEY(job_id) REFERENCES oa_recruit_job(id)
);
CREATE TABLE IF NOT EXISTS oa_delivery_project_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    content VARCHAR(4000) NOT NULL,
    payload_json TEXT,
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id)
);

INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341800,1,0,'项目管理','DeliveryProjects','/delivery','Layout','iconfont-zixiangmukanban',4,0,'',0,1,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341800);
INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341801,1,341800,'项目总览（旧入口）','DeliveryOverview','overview','eos/delivery/overview/index','iconfont-chengbenfenxi-',1,1,'delivery:overview:list',0,1,'1'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341801);
INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341802,1,341800,'项目总览','DeliveryLedger','projects','eos/delivery/projects/index','iconfont-zixiangmukanban',1,0,'delivery:project:list',0,1,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341802);
INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341803,1,341800,'交付人员','DeliveryPeople','people','eos/delivery/people/index','iconfont-tuandui',3,0,'delivery:people:list',0,1,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341803);

INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status)
SELECT 341305,1,341800,'我的项目','DeliveryMyProjects','my-projects','eos/recruitment/myProjects/index','iconfont-zixiangmukanban',2,0,'recruit:myproject:list',0,1,'0'
WHERE NOT EXISTS(SELECT 1 FROM sys_module WHERE module_id=341305);
UPDATE sys_module SET parent_id=341800,module_name='我的项目',route_name='DeliveryMyProjects',path='my-projects',component='eos/recruitment/myProjects/index',module_sort=2,hidden=0,status='0' WHERE module_id=341305;
