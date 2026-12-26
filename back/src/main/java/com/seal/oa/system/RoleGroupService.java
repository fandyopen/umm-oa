package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Role folders only organize roles; changing folders never changes role grants or members. */
@Service
public class RoleGroupService {
    private final JdbcTemplate jdbc;
    private final SystemService system;
    public RoleGroupService(JdbcTemplate jdbc, SystemService system) { this.jdbc=jdbc;this.system=system; }
    private long tenant() { return system.requireCurrentUser().tenantId(); }
    private String text(Object v) { return v==null?"":String.valueOf(v).trim(); }
    private long id(Object v) {
        try { return Long.parseLong(text(v)); } catch (Exception e) { throw new ApiException(400,"分组编号无效"); }
    }
    private Map<String,Object> group(long group) {
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM sys_role_group WHERE group_id=? AND tenant_id=?",group,tenant()));
        if(rows.isEmpty())throw new ApiException(404,"角色分组不存在或不属于当前企业");
        return rows.get(0);
    }
    private void lock() {
        // Existing installations use explicit folder IDs; serialize their allocation across tenants.
        jdbc.queryForList("SELECT tenant_id FROM sys_tenant ORDER BY tenant_id FOR UPDATE");
    }
    private List<Map<String,Object>> ungrouped() {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id,r.role_name,r.role_key,r.role_sort,r.status,r.data_scope,0 AS group_id
                FROM sys_role r WHERE r.tenant_id=? AND r.del_flag='0' AND r.role_id<>1
                AND NOT EXISTS(SELECT 1 FROM sys_role_group_member m JOIN sys_role_group g
                    ON g.group_id=m.group_id WHERE m.role_id=r.role_id AND g.tenant_id=r.tenant_id)
                ORDER BY r.role_sort,r.role_id
                """,tenant()));
    }
    public List<Map<String,Object>> list() {
        var groups=new ArrayList<>(JdbcMaps.camelCase(jdbc.queryForList("SELECT group_id,parent_id,group_name,sort,create_time FROM sys_role_group WHERE tenant_id=? ORDER BY sort,group_id",tenant())));
        for(var g:groups)g.put("roles",JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.role_id,r.role_name,r.role_key,r.role_sort,r.status,r.data_scope,m.group_id
                FROM sys_role r JOIN sys_role_group_member m ON m.role_id=r.role_id
                WHERE m.group_id=? AND r.tenant_id=? AND r.del_flag='0' AND r.role_id<>1 ORDER BY r.role_sort,r.role_id
                """,g.get("groupId"),tenant())));
        var loose=ungrouped();
        if(!loose.isEmpty())groups.add(new LinkedHashMap<>(Map.of("groupId",0L,"parentId",0L,"groupName","未分组角色","sort",Long.MAX_VALUE,"ungrouped",true,"roles",loose)));
        return groups;
    }
    private long create(String name,long parent,long sort) {
        duplicate(name,parent,0);
        long next=jdbc.queryForObject("SELECT COALESCE(MAX(group_id),0)+1 FROM sys_role_group",Long.class);
        jdbc.update("INSERT INTO sys_role_group(group_id,tenant_id,parent_id,group_name,sort) VALUES(?,?,?,?,?)",next,tenant(),parent,name,sort);
        return next;
    }
    private void duplicate(String name,long parent,long except) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_group WHERE tenant_id=? AND parent_id=? AND group_name=? AND group_id<>?",Long.class,tenant(),parent,name,except)>0)
            throw new ApiException(409,"同一上级下已存在同名角色分组");
    }
    private long materialize(String name) {
        var existing=jdbc.queryForList("SELECT group_id FROM sys_role_group WHERE tenant_id=? AND parent_id=0 AND group_name=?",Long.class,tenant(),name);
        long target=existing.isEmpty()?create(name,0,0):existing.get(0);
        for(var r:ungrouped())assignInternal(((Number)r.get("roleId")).longValue(),target);
        return target;
    }
    @Transactional public long save(Map<String,Object> body) {
        lock();
        String name=text(body.get("groupName"));
        if(name.isEmpty()||name.length()>100)throw new ApiException(400,"分组名称必填且不能超过100字");
        if(Boolean.TRUE.equals(body.get("fromUngrouped")))return materialize(name);
        long current=body.get("groupId")==null?0:id(body.get("groupId"));
        var old=current==0?Map.<String,Object>of():group(current);
        long parent=body.containsKey("parentId")?id(body.get("parentId")):((Number)old.getOrDefault("parentId",0L)).longValue();
        if(Boolean.TRUE.equals(body.get("parentUngrouped")))parent=materialize("未分组角色");
        Set<Long> seen=new HashSet<>();
        for(long p=parent;p!=0;p=((Number)group(p).get("parentId")).longValue()) {
            if(p==current||!seen.add(p))throw new ApiException(400,"上级分组不能是自身或其子分组");
        }
        long sort=body.containsKey("sort")?id(body.get("sort")):((Number)old.getOrDefault("sort",0L)).longValue();
        if(current==0)return create(name,parent,sort);
        duplicate(name,parent,current);
        jdbc.update("UPDATE sys_role_group SET group_name=?,parent_id=?,sort=? WHERE group_id=? AND tenant_id=?",name,parent,sort,current,tenant());
        return current;
    }
    @Transactional public void remove(long current,Long target) {
        lock();
        if(current==0) {
            if(target==null||target<=0)throw new ApiException(400,"请选择接收未分组角色的目标分组，角色及权限会保留");
            group(target);
            for(var r:ungrouped())assignInternal(((Number)r.get("roleId")).longValue(),target);
            return;
        }
        var old=group(current);long parent=((Number)old.get("parentId")).longValue();
        var children=jdbc.queryForList("SELECT group_id,group_name FROM sys_role_group WHERE parent_id=? AND tenant_id=?",current,tenant());
        for(var child:children)if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_group WHERE tenant_id=? AND parent_id=? AND group_name=? AND group_id NOT IN (?,?)",Long.class,tenant(),parent,child.get("group_name"),child.get("group_id"),current)>0)
            throw new ApiException(409,"子分组上移后与同级分组重名，请先修改子分组名称");
        var roles=jdbc.queryForList("SELECT m.role_id FROM sys_role_group_member m JOIN sys_role r ON r.role_id=m.role_id WHERE m.group_id=? AND r.tenant_id=?",Long.class,current,tenant());
        for(long role:roles)assignInternal(role,parent);
        jdbc.update("UPDATE sys_role_group SET parent_id=? WHERE parent_id=? AND tenant_id=?",parent,current,tenant());
        jdbc.update("DELETE FROM sys_role_group WHERE group_id=? AND tenant_id=?",current,tenant());
    }
    @Transactional public void assign(long role,long target) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_role WHERE role_id=? AND tenant_id=? AND del_flag='0'",Long.class,role,tenant())==0)
            throw new ApiException(404,"角色不存在或不属于当前企业");
        if(target>0)group(target);
        else if(target<0)throw new ApiException(400,"分组编号无效");
        assignInternal(role,target);
    }
    private void assignInternal(long role,long group) {
        jdbc.update("DELETE FROM sys_role_group_member WHERE role_id=?",role);
        if(group>0)jdbc.update("INSERT INTO sys_role_group_member(group_id,role_id) VALUES(?,?)",group,role);
    }
}
