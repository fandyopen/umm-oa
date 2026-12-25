package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.web.RequiresModuleAction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;

@RestController
public class PermissionInspectionController {
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final DataScopeService scopes;
    public PermissionInspectionController(JdbcTemplate jdbc,SystemService system,DataScopeService scopes){this.jdbc=jdbc;this.system=system;this.scopes=scopes;}

    @GetMapping("/system/permissions/sources")
    @RequiresModuleAction(moduleId=340597,action="access")
    public Map<String,Object> sources(@RequestParam String account){
        String query=account.trim();if(query.isEmpty())throw new ApiException(400,"请输入准确账号或手机号");
        var users=JdbcMaps.camelCase(jdbc.queryForList("SELECT user_id,user_name,nick_name,dept_id FROM sys_user WHERE tenant_id=? AND del_flag='0' AND (user_name=? OR phonenumber=?)",system.requireCurrentUser().tenantId(),query,query));
        if(users.size()!=1)throw new ApiException(404,"未找到唯一的成员账号");
        var user=users.get(0);long id=((Number)user.get("userId")).longValue();
        if(!scopes.canAccess(AuthContext.userId(),user.get("deptId"),id))throw new ApiException(403,"该成员不在可查看的数据范围内");
        var roles=JdbcMaps.camelCase(jdbc.queryForList("SELECT r.role_id,r.role_name,r.data_scope FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id WHERE ur.user_id=? AND r.tenant_id=? AND r.status='0' AND r.del_flag='0'",id,system.requireCurrentUser().tenantId()));
        var grants=new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_name,m.module_name,a.module_id,a.action_code,a.action_name
                FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id
                JOIN sys_role_module_action ra ON ra.role_id=r.role_id
                JOIN sys_module_action a ON a.module_id=ra.module_id AND a.action_code=ra.action_code
                JOIN sys_module m ON m.module_id=a.module_id AND m.tenant_id=r.tenant_id
                WHERE ur.user_id=? AND r.tenant_id=? AND r.status='0' AND r.del_flag='0' AND a.status='0' AND m.status='0'
                ORDER BY r.role_name,m.module_sort,a.action_sort,a.action_code
                """,id,system.requireCurrentUser().tenantId())));
        grants.forEach(row->row.put("grantSource","动作授权"));
        grants.addAll(JdbcMaps.camelCase(jdbc.queryForList("SELECT r.role_name,m.module_name,m.module_id,'access' AS action_code,'页面／分组访问' AS action_name,'页面授权' AS grant_source FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id JOIN sys_role_module rm ON rm.role_id=r.role_id JOIN sys_module m ON m.module_id=rm.module_id AND m.tenant_id=r.tenant_id WHERE ur.user_id=? AND r.tenant_id=? AND r.status='0' AND r.del_flag='0' AND m.status='0' AND m.component NOT IN ('Layout')",id,system.requireCurrentUser().tenantId())));
        grants.forEach(BusinessPermissionPolicy::describe);
        return ApiResult.ok(Map.of("user",user,"roles",roles,"grants",grants,"superAdmin",system.isUnrestricted(id),"hint","多个启用角色的权限合并生效；管理权限包含该模块业务操作，敏感查看与导出需单独授权。"));
    }
}
