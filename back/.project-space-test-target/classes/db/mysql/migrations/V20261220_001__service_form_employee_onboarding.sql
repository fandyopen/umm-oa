-- Supplemental employee metadata never rewrites the approved financial snapshot.
CREATE TABLE IF NOT EXISTS oa_project_form_employee (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    form_id BIGINT NOT NULL,
    phone VARCHAR(32) NOT NULL,
    profile_json TEXT NOT NULL,
    create_by BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(form_id) REFERENCES oa_project_service_form(id),
    UNIQUE(form_id,phone)
);
-- Persist an ID once. Renaming a department must not change the default.
INSERT INTO sys_config(config_name,config_key,config_value,remark)
SELECT '项目员工默认外包部门',CONCAT('project.workforce.defaultDeptId.',d.tenant_id),CAST(MIN(d.dept_id) AS CHAR),
       '服务表单自动建档使用的外包部门ID；可在参数设置修改，不能填写内部部门'
FROM sys_dept d WHERE d.dept_type='outsourced' AND d.status='0' AND d.del_flag='0'
AND NOT EXISTS(SELECT 1 FROM sys_config c WHERE c.config_key=CONCAT('project.workforce.defaultDeptId.',d.tenant_id))
GROUP BY d.tenant_id;
