package com.seal.oa.oa;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component @Order(20)
public class DepartmentDashboardMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public DepartmentDashboardMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String key="department_project_profit_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.update("INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341805,tenant_id,341800,'部门看板','DeliveryDepartmentDashboard','department-dashboard','eos/delivery/departmentDashboard/index','iconfont-chengbenfenxi-',5,0,'delivery:department-dashboard:list',0,1,'0' FROM sys_module WHERE module_id=341800 AND NOT EXISTS(SELECT 1 FROM sys_module existing WHERE existing.module_id=341805)");
        for(long module:new long[]{341112,341805})for(String action:new String[]{"view_profit","view_commission"})jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,status) SELECT ?,?,?,?,'','0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code=?)",module,action,action.equals("view_profit")?"查看成本与预计毛利":"查看人员提成统计","module:"+module+":"+action,module,action);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
