package com.seal.oa.delivery;

import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(34)
public class UnifiedMyProjectsMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public UnifiedMyProjectsMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        String marker="unified_three_department_my_projects_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,marker)>0)return;
        page(341208,340310,"CrmMyProjects","eos/crm/myProjects/index","crm:myproject:list");
        page(341307,341300,"RecruitmentPersonalProjects","eos/recruitment/personalProjects/index","recruit:personalproject:list");
        // Reuse existing read-only business access; no financial, approval or editing actions are granted.
        grant(341208,"340352,341201,341207");grant(341307,"341302,341303,341306");
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",marker);
    }
    private void page(long module,long parent,String route,String component,String permission){
        jdbc.update("INSERT INTO sys_module(module_id,tenant_id,parent_id,module_name,route_name,path,component,icon,module_sort,hidden,perms,has_flow,no_cache,status) SELECT ?,tenant_id,?,'我的项目',?,'my-projects',?,'iconfont-zixiangmukanban',2,0,?,0,1,'0' FROM sys_module WHERE module_id=? AND NOT EXISTS(SELECT 1 FROM sys_module m WHERE m.module_id=?)",module,parent,route,component,permission,parent,module);
    }
    private void grant(long module,String sources){
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT rm.role_id,? FROM sys_role_module rm JOIN sys_role r ON r.role_id=rm.role_id WHERE rm.module_id IN ("+sources+") AND r.status='0' AND r.del_flag='0' AND NOT EXISTS(SELECT 1 FROM sys_role_module x WHERE x.role_id=rm.role_id AND x.module_id=?)",module,module);
    }
}
