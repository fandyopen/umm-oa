package com.seal.oa.oa;

import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Contract counts are identities across all lifecycle states, independent of signed financial facts. */
@Service
public class ContractRelationshipService {
    private final JdbcTemplate jdbc;
    private final SystemService system;
    public ContractRelationshipService(JdbcTemplate jdbc,SystemService system){this.jdbc=jdbc;this.system=system;}
    public boolean createdBy(Map<String,Object> row,long user,String username){return user>0&&(String.valueOf(user).equals(text(row.get("createBy")))||!username.isBlank()&&username.equals(text(row.get("createBy"))));}
    public Set<Long> scope(Collection<Map<String,Object>> projects,Map<String,String> query,boolean includePersonal){
        var user=system.requireCurrentUser();var linked=new HashSet<Long>();projects.forEach(p->linked.add(id(p.get("contractId"))));
        var ids=new LinkedHashSet<Long>();String keyword=text(query.get("keyword")).trim().toLowerCase(Locale.ROOT);
        for(var row:JdbcMaps.camelCase(jdbc.queryForList("SELECT c.id,c.customer_id,c.name,c.code,c.create_by,m.name AS customer_name,m.owner_user_id FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id WHERE c.tenant_id=? AND c.deleted=0",user.tenantId()))){
            long contract=id(row.get("id"));boolean personal=includePersonal&&(id(row.get("ownerUserId"))==user.userId()||createdBy(row,user.userId(),user.username()));
            boolean filter=(text(query.get("contractId")).isBlank()||id(query.get("contractId"))==contract)&&(text(query.get("customerId")).isBlank()||id(query.get("customerId"))==id(row.get("customerId")))&&(keyword.isBlank()||List.of("name","code","customerName").stream().anyMatch(k->text(row.get(k)).toLowerCase(Locale.ROOT).contains(keyword)));
            if(linked.contains(contract)||personal&&filter)ids.add(contract);
        }
        return ids;
    }
    public String username(long user){return jdbc.queryForList("SELECT user_name FROM sys_user WHERE user_id=? AND tenant_id=?",String.class,user,system.requireCurrentUser().tenantId()).stream().findFirst().orElse("");}
    public List<Map<String,Object>> people(List<Map<String,Object>> visible){
        var owners=new HashSet<Long>();var creators=new HashSet<String>();for(var row:visible){owners.add(id(row.get("ownerUserId")));creators.add(text(row.get("createBy")));}
        var user=system.requireCurrentUser();owners.add(user.userId());
        return JdbcMaps.camelCase(jdbc.queryForList("SELECT user_id AS id,nick_name AS name,user_name FROM sys_user WHERE tenant_id=? ORDER BY nick_name,user_id",user.tenantId())).stream().filter(p->owners.contains(id(p.get("id")))||creators.contains(text(p.get("userName")))||creators.contains(text(p.get("id")))).map(p->Map.<String,Object>of("id",p.get("id"),"name",text(p.get("name")))).toList();
    }
    private static String text(Object value){return value==null?"":String.valueOf(value);}
    private static long id(Object value){try{return Long.parseLong(text(value));}catch(RuntimeException e){return 0;}}
}
