package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Explicit defaults for newly provisioned external accounts; never resets maintained role permissions. */
@Service
public class ProjectEmployeeRoleService {
    private final JdbcTemplate jdbc;
    public ProjectEmployeeRoleService(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Transactional
    public long ensure(long tenant) {
        jdbc.queryForList("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",tenant);
        var roles=jdbc.queryForList("SELECT role_id,status,del_flag FROM sys_role WHERE tenant_id=? AND role_key='project_employee' ORDER BY role_id",tenant);
        if(!roles.isEmpty()) {
            var role=roles.get(0);
            if(!"0".equals(role.get("status"))||!"0".equals(role.get("del_flag"))) throw new ApiException(409,"项目员工自助角色已停用，请在角色管理中检查");
            return ((Number)role.get("role_id")).longValue();
        }
        jdbc.update("INSERT INTO sys_role(tenant_id,role_name,role_key,data_scope,remark) VALUES(?,'项目员工自助','project_employee','5','默认仅本人已发布工资条；可在角色管理维护')",tenant);
        long role=jdbc.queryForObject("SELECT role_id FROM sys_role WHERE tenant_id=? AND role_key='project_employee'",Long.class,tenant);
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) VALUES(?,341006)",role);
        return role;
    }
    @Transactional
    public void grantIfUnassigned(long user) {
        var accounts=jdbc.queryForList("SELECT u.tenant_id FROM sys_user u JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.user_id=? AND d.dept_type='outsourced'",user);
        if(accounts.isEmpty() || jdbc.queryForObject("SELECT COUNT(*) FROM sys_user_role WHERE user_id=?",Long.class,user)>0) return;
        long role=ensure(((Number)accounts.get(0).get("tenant_id")).longValue());
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)",user,role);
    }
}
