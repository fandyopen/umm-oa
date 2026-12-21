package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Confirmed recruitment entries remain separate from employment accounts. */
@Component @Order(19)
public class RecruitmentSpaceMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public RecruitmentSpaceMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_project_recruit_entry(
                  id BIGINT AUTO_INCREMENT PRIMARY KEY,project_id BIGINT NOT NULL,application_id BIGINT,
                  job_id BIGINT,staff_name VARCHAR(100) NOT NULL,mobile VARCHAR(40) NOT NULL,
                  entry_date DATE NOT NULL,employment_employer VARCHAR(16) NOT NULL DEFAULT 'client',
                  project_employee_id BIGINT,onboarding_request_id BIGINT,revision INT NOT NULL DEFAULT 0,
                  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(project_id,application_id),
                  FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE)
                """);
        String marker="recruitment_project_space_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        // Historical entry records never create employee accounts or change their labor relationship.
        jdbc.update("""
                INSERT INTO oa_project_recruit_entry(project_id,application_id,job_id,staff_name,mobile,entry_date)
                SELECT pj.project_id,a.id,a.job_id,t.name,COALESCE(t.phone,''),a.actual_entry_date
                FROM oa_recruit_application a JOIN oa_recruit_talent t ON t.id=a.talent_id
                JOIN oa_delivery_project_job pj ON pj.job_id=a.job_id
                WHERE a.actual_entry_date IS NOT NULL AND a.stage IN ('entered','guarantee','completed','exited')
                  AND NOT EXISTS(SELECT 1 FROM oa_project_recruit_entry e WHERE e.project_id=pj.project_id AND e.application_id=a.id)
                """);
        jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,builtin,status) SELECT 341802,'recruit_staff','确认项目增员','project:recruit:staff','delivery.recruit.staff',0,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341802 AND action_code='recruit_staff')");
        jdbc.update("INSERT INTO sys_role_module_action(role_id,module_id,action_code) SELECT DISTINCT a.role_id,341802,'recruit_staff' FROM sys_role_module_action a WHERE a.module_id=341802 AND a.action_code='workforce' AND NOT EXISTS(SELECT 1 FROM sys_role_module_action n WHERE n.role_id=a.role_id AND n.module_id=341802 AND n.action_code='recruit_staff')");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
}
