package com.seal.oa.hr;

import static com.seal.oa.hr.HrData.*;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcGeneratedKeys;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolve the company folder without side effects. Only effective onboarding may bind a child. */
@Service
public class ProjectWorkforceDepartmentService {
    private final HrData d;

    public ProjectWorkforceDepartmentService(HrData d) { this.d = d; }

    private long tenant() { return d.system.requireCurrentUser().tenantId(); }

    public Map<String,Object> parent() {
        long tenant = tenant();
        // Older installations can still point at a deleted seed department.
        var rows = d.rows("""
                SELECT dep.dept_id AS id,dep.dept_name AS name,c.config_value AS configured
                FROM sys_dept dep JOIN sys_tenant t ON t.tenant_id=dep.tenant_id
                LEFT JOIN sys_config c ON c.config_key=? AND c.config_value=CONCAT('',dep.dept_id)
                WHERE dep.tenant_id=? AND dep.dept_type='outsourced' AND dep.status='0' AND dep.del_flag='0'
                  AND (c.config_value IS NOT NULL OR (dep.dept_name='外包项目' AND dep.parent_id=t.company_dept_id))
                  AND NOT EXISTS (SELECT 1 FROM sys_dept p WHERE p.dept_id=dep.parent_id AND p.dept_type='outsourced')
                ORDER BY CASE WHEN c.config_value IS NOT NULL THEN 0 ELSE 1 END,dep.dept_id
                """, "project.workforce.defaultDeptId."+tenant,tenant);
        if(rows.isEmpty() || (rows.size()>1 && rows.get(0).get("configured")==null)) return Map.of();
        var row=rows.get(0);
        return Map.of("id",row.get("id"),"name",row.get("name"));
    }

    public long requireParent(Object submitted) {
        long parent=optionalId(parent().get("id"));
        if(parent==0) throw new ApiException(409,"请在组织架构启用“外包项目”外包部门，或在参数设置中配置默认外包部门");
        if(!text(submitted).isEmpty() && id(submitted)!=parent)
            throw new ApiException(409,"外包项目的上级部门已变更，请刷新后重新提交");
        return parent;
    }

    public String displayName(long project, String name) {
        var linked=d.rows("""
                SELECT dep.dept_name FROM oa_delivery_project p JOIN sys_dept dep
                ON dep.dept_id=p.workforce_dept_id AND dep.tenant_id=p.tenant_id AND dep.del_flag='0'
                WHERE p.id=? AND p.tenant_id=?
                """,project,tenant());
        return linked.isEmpty()?childName(name,project,false):text(linked.get(0).get("deptName"));
    }

    private String childName(String name,long project,boolean duplicate) {
        String suffix="（#"+project+"）";
        if(!duplicate && name.codePointCount(0,name.length())<=64) return name;
        int length=Math.min(name.codePointCount(0,name.length()),64-suffix.length());
        return name.substring(0,name.offsetByCodePoints(0,length))+suffix;
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public long ensure(long project,long parent) {
        long tenant=tenant();
        var p=d.one("SELECT name,workforce_dept_id FROM oa_delivery_project WHERE id=? AND tenant_id=? AND deleted=0 FOR UPDATE",project,tenant);
        long linked=optionalId(p.get("workforceDeptId"));
        // Use the same parent lock as manual department creation, including sibling ordering.
        var roots=d.rows("""
                SELECT ancestors FROM sys_dept WHERE tenant_id=? AND dept_id=? AND dept_type='outsourced'
                AND del_flag='0' AND status='0' FOR UPDATE
                """,tenant,parent);
        if(roots.isEmpty()) throw new ApiException(409,"外包项目的上级部门已删除或停用，请检查组织架构");
        if(linked!=0) {
            var children=d.rows("SELECT * FROM sys_dept WHERE tenant_id=? AND dept_id=? AND del_flag='0' FOR UPDATE",tenant,linked);
            if(!children.isEmpty()) {
                var child=children.get(0);
                if(id(child.get("parentId"))!=parent || !"outsourced".equals(child.get("deptType")) || !"0".equals(child.get("status")))
                    throw new ApiException(409,"项目子部门已移动、停用或类型不符，请先核对组织架构");
                return linked;
            }
        }
        String name=required(p.get("name"),"项目名称",200);
        for(boolean duplicate:new boolean[]{false,true}) {
            String label=childName(name,project,duplicate);
            var matches=d.rows("""
                    SELECT dept_id,dept_type,status FROM sys_dept
                    WHERE tenant_id=? AND parent_id=? AND dept_name=? AND del_flag='0' FOR UPDATE
                    """,tenant,parent,label);
            long child;
            if(matches.isEmpty()) {
                int order=d.jdbc.queryForObject("SELECT COALESCE(MAX(order_num),-1)+1 FROM sys_dept WHERE parent_id=? AND del_flag='0'",Integer.class,parent);
                child=JdbcGeneratedKeys.insert(d.jdbc,"""
                        INSERT INTO sys_dept(tenant_id,parent_id,ancestors,dept_name,dept_type,order_num,status,del_flag)
                        VALUES(?,?,?,?,'outsourced',?,'0','0')
                        ""","dept_id","项目子部门创建失败",tenant,parent,text(roots.get(0).get("ancestors"))+","+parent,label,order);
            } else {
                if(matches.size()!=1) throw new ApiException(409,"外包项目下有多个同名子部门，请先核对："+label);
                var existing=matches.get(0);
                child=id(existing.get("deptId"));
                if(!d.rows("SELECT id FROM oa_delivery_project WHERE workforce_dept_id=? FOR UPDATE",child).isEmpty()) continue;
                if(!"outsourced".equals(existing.get("deptType")) || !"0".equals(existing.get("status")))
                    throw new ApiException(409,"项目同名子部门已停用或不是外包类型，请先核对："+label);
            }
            d.jdbc.update("UPDATE oa_delivery_project SET workforce_dept_id=? WHERE tenant_id=? AND id=?",child,tenant,project);
            return child;
        }
        throw new ApiException(409,"项目子部门名称冲突，请先核对组织架构");
    }
}
