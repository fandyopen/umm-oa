package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcGeneratedKeys;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class CompanyDepartmentService {
    private final JdbcTemplate jdbc;
    public CompanyDepartmentService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public long root(long tenant){
        var rows=jdbc.queryForList("SELECT d.dept_id FROM sys_tenant t JOIN sys_dept d ON d.dept_id=t.company_dept_id AND d.tenant_id=t.tenant_id AND d.del_flag='0' WHERE t.tenant_id=?",Long.class,tenant);
        if(rows.isEmpty())throw new ApiException(409,"公司组织根节点尚未初始化，请重新启动后端后重试");
        return rows.get(0);
    }
    @Transactional public long normalize(long tenant){
        var tenants=jdbc.queryForList("SELECT tenant_name,company_dept_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE",tenant);
        if(tenants.isEmpty())throw new ApiException(404,"公司不存在");
        var company=tenants.get(0);long root=number(company.get("company_dept_id"));
        if(root==0||jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE dept_id=? AND tenant_id=? AND del_flag='0'",Integer.class,root,tenant)==0){
            // Reuse a real company node if one exists; never assume that an old numeric ID still belongs to it.
            var roots=jdbc.queryForList("SELECT dept_id FROM sys_dept WHERE tenant_id=? AND parent_id=0 AND del_flag='0' AND dept_name IN (?,'公司') ORDER BY dept_id",Long.class,tenant,company.get("tenant_name"));
            root=roots.isEmpty()?JdbcGeneratedKeys.insert(jdbc,"INSERT INTO sys_dept(tenant_id,parent_id,ancestors,dept_name,dept_type,order_num,status,del_flag) VALUES(?,0,'0',?,'internal',0,'0','0')","dept_id","公司根节点创建失败",tenant,company.get("tenant_name")):roots.get(0);
            jdbc.update("UPDATE sys_tenant SET company_dept_id=? WHERE tenant_id=?",root,tenant);
        }
        var rows=jdbc.queryForList("SELECT dept_id,parent_id,ancestors FROM sys_dept WHERE tenant_id=? AND del_flag='0' FOR UPDATE",tenant);
        var parents=new LinkedHashMap<Long,Long>();for(var row:rows)parents.put(number(row.get("dept_id")),number(row.get("parent_id")));
        parents.put(root,0L);
        for(long id:new ArrayList<>(parents.keySet()))if(id!=root&&(parents.get(id)==0||!parents.containsKey(parents.get(id))))parents.put(id,root);
        // Broken cycles are attached once at the company, retaining all other links.
        for(long id:parents.keySet()){
            var seen=new HashSet<Long>();long cursor=id;
            while(cursor!=root&&cursor!=0){if(!seen.add(cursor)){parents.put(cursor,root);break;}cursor=parents.getOrDefault(cursor,root);}
        }
        for(var row:rows){long id=number(row.get("dept_id")),parent=parents.get(id);var chain=new ArrayList<Long>();long cursor=parent;while(cursor>0){chain.add(cursor);cursor=parents.getOrDefault(cursor,0L);}Collections.reverse(chain);String ancestors="0";for(long ancestor:chain)ancestors+=","+ancestor;
            if(parent!=number(row.get("parent_id"))||!ancestors.equals(row.get("ancestors")))jdbc.update("UPDATE sys_dept SET parent_id=?,ancestors=?,update_time=CURRENT_TIMESTAMP WHERE dept_id=? AND tenant_id=?",parent,ancestors,id,tenant);
        }
        return root;
    }
    private long number(Object value){return value instanceof Number n?n.longValue():0;}
}
