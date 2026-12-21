package com.seal.oa.oa;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Independent recruitment permissions; existing roles keep their configured grants. */
@Component @Order(21)
public class RecruitmentDashboardMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public RecruitmentDashboardMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override @Transactional public void run(ApplicationArguments args){
        String key="recruitment_profit_dashboards_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.update("INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT 341306,tenant_id,341300,'我的看板','RecruitmentMyDashboard','my-dashboard','eos/recruitment/myDashboard/index','iconfont-chengbenfenxi-',0,0,'recruit:mydashboard:list',0,1,'0' FROM sys_module WHERE module_id=341300 AND NOT EXISTS(SELECT 1 FROM sys_module existing WHERE existing.module_id=341306)");
        for(long module:new long[]{341306,341304})for(String action:new String[]{"view_profit","view_commission"}){
            if(module==341306&&action.equals("view_commission"))continue;
            jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,handler_key,status) SELECT ?,?,?,?,'','0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=? AND action_code=?)",module,action,action.equals("view_profit")?"查看成本与预计毛利":"查看人员提成统计","module:"+module+":"+action,module,action);
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
}
