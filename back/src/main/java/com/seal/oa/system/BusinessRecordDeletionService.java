package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Creator-authorized document deletion. Never recursively deletes another business's records. */
@Service
public class BusinessRecordDeletionService {
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy private BusinessCleanupService cleanup;
    private final JdbcTemplate jdbc;private final SystemService system;private final DataTableService data;private final ObjectMapper json;
    private static final Set<String> STATES=Set.of("draft","cancelled","canceled","void","voided");
    public BusinessRecordDeletionService(JdbcTemplate jdbc,SystemService system,DataTableService data,ObjectMapper json){this.jdbc=jdbc;this.system=system;this.data=data;this.json=json;}
    private static String text(Object v){return v==null?"":String.valueOf(v);}
    private static long number(Object v){try{return Long.parseLong(text(v));}catch(Exception e){return 0;}}
    private Map<String,Object> row(BusinessRecordRegistry.Kind kind,long id,boolean lock){
        var user=system.requireCurrentUser();var rows=data.businessRowsByIds(kind.table(),List.of(id),user.tenantId());
        if(rows.isEmpty())throw new ApiException(404,"业务记录不存在或已删除");var row=rows.get(0);
        if(!kind.discriminator().isBlank()&&!kind.value().equals(text(row.get(kind.discriminator()))))throw new ApiException(404,"记录不属于当前业务列表");
        if(number(row.get("deleted"))!=0)throw new ApiException(404,"业务记录已删除");return row;
    }
    public void captureCreator(String table,long id,long creator){
        if(!BusinessRecordRegistry.TABLES.contains(table)||creator<=0)return;
        var users=jdbc.queryForList("SELECT tenant_id FROM sys_user WHERE user_id=?",creator);if(users.isEmpty())return;
        jdbc.update("INSERT INTO sys_business_record_creator(table_name,record_id,tenant_id,creator_user_id) SELECT ?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM sys_business_record_creator WHERE table_name=? AND record_id=?)",table,id,users.get(0).get("tenant_id"),creator,table,id);
    }
    private long creator(BusinessRecordRegistry.Kind kind,Map<String,Object> row){
        long id=number(row.get("id")),tenant=system.requireCurrentUser().tenantId();
        var owners=jdbc.queryForList("SELECT creator_user_id FROM sys_business_record_creator WHERE table_name=? AND record_id=? AND tenant_id=?",kind.table(),id,tenant);
        if(!owners.isEmpty())return number(owners.get(0).get("creator_user_id"));
        if(kind.creator().isBlank())return 0;
        Object source=row.get(kind.creator());long owner;
        if(kind.username()){
            var users=jdbc.queryForList("SELECT user_id FROM sys_user WHERE user_name=? AND tenant_id=?",text(source),tenant);owner=users.size()==1?number(users.get(0).get("user_id")):0;
        }else owner=number(source);
        if(owner>0&&jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE user_id=? AND tenant_id=?",Integer.class,owner,tenant)>0)captureCreator(kind.table(),id,owner);else owner=0;
        return owner;
    }
    private boolean permission(BusinessRecordRegistry.Kind kind){long user=AuthContext.userId();return system.isSuperAdminIdentity(user)||kind.modules().stream().anyMatch(module->system.hasModuleAccess(user,module)&&system.hasModuleAction(user,module,"remove"));}
    public void requireCreator(String key,long id){var kind=BusinessRecordRegistry.kind(key);var row=row(kind,id,false);if(!permission(kind)||!system.isSuperAdminIdentity(AuthContext.userId())&&creator(kind,row)!=AuthContext.userId())throw new ApiException(403,"仅有删除权限的创建人或超级管理员可删除此记录");}
    private boolean allowedState(BusinessRecordRegistry.Kind kind,Map<String,Object> row){String state=text(row.get(kind.state()));return STATES.contains(state)||kind.key().equals("job")&&state.equals("closed")||kind.key().equals("contract")&&state.equals("completed");}
    private void authorize(BusinessRecordRegistry.Kind kind,Map<String,Object> row){
        if(!permission(kind))throw new ApiException(403,"请先配置当前业务模块的删除权限");
        if(!allowedState(kind,row))throw new ApiException(409,"仅草稿、已取消或已作废单据允许删除；已关闭职位、已结案合同沿用原规则");
        if(!system.isSuperAdminIdentity(AuthContext.userId())&&creator(kind,row)!=AuthContext.userId())throw new ApiException(403,"仅创建人或超级管理员可删除此记录");
    }
    public Map<String,Object> capabilities(List<Map<String,Object>> records){
        var user=system.requireCurrentUser();if(records.size()>200)throw new ApiException(400,"每次最多查询200条记录的删除权限");var result=new LinkedHashMap<String,Object>();var groups=new LinkedHashMap<String,List<Long>>();
        for(var selected:records){String key=text(selected.get("kind"));long id=number(selected.get("id"));result.put(key+":"+id,Map.of("allowed",false));if(BusinessRecordRegistry.KINDS.containsKey(key)&&id>0)groups.computeIfAbsent(key,k->new ArrayList<>()).add(id);}
        boolean admin=system.isSuperAdminIdentity(user.userId());
        for(var group:groups.entrySet()){
            var kind=BusinessRecordRegistry.kind(group.getKey());if(!admin&&!permission(kind))continue;
            var ids=group.getValue().stream().distinct().toList();var owners=new HashMap<Long,Long>();
            if(!admin){var args=new ArrayList<Object>();args.add(kind.table());args.add(user.tenantId());args.addAll(ids);for(var owner:jdbc.queryForList("SELECT record_id,creator_user_id FROM sys_business_record_creator WHERE table_name=? AND tenant_id=? AND record_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")",args.toArray()))owners.put(number(owner.get("record_id")),number(owner.get("creator_user_id")));}
            for(var r:data.businessRowsByIds(kind.table(),ids,user.tenantId())){
                long id=number(r.get("id"));if(number(r.get("deleted"))!=0||!allowedState(kind,r)||!kind.discriminator().isBlank()&&!kind.value().equals(text(r.get(kind.discriminator()))))continue;
                boolean own=owners.containsKey(id)?owners.get(id)==user.userId():!kind.creator().isBlank()&&(kind.username()?text(r.get(kind.creator())).equals(user.username()):number(r.get(kind.creator()))==user.userId());
                if(admin||own){result.put(kind.key()+":"+id,Map.of("allowed",true));if(!admin&&kind.username()&&!owners.containsKey(id))captureCreator(kind.table(),id,user.userId());}
            }
        }return result;
    }
    private void idle(BusinessRecordRegistry.Kind kind,Map<String,Object> row){
        var requests=new LinkedHashSet<Long>();for(String field:List.of("workflow_request_id","service_workflow_request_id","lifecycle_request_id","review_request_id","assignment_request_id"))if(number(row.get(field))>0)requests.add(number(row.get(field)));
        for(long request:requests)if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_workflow_request WHERE id=? AND status='running'",Integer.class,request)>0)throw new ApiException(409,"该单据仍在审批或办理中，请先撤回或取消流程");
        long id=number(row.get("id"));
        if(Set.of("job","talent","application").contains(kind.key())&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_approval WHERE entity_type=? AND entity_id=? AND status='pending'",Integer.class,kind.key(),id)>0)throw new ApiException(409,"该记录仍有待审批事项，请先处理审批");
        if(kind.key().equals("project-handover")&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=? OR handover_source_id=?",Integer.class,id,id)>0)throw new ApiException(409,"交接单已被项目采用，须保留共享资料及采用版本");
        if(kind.key().equals("payroll")&&(number(row.get("published"))>0||jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",Integer.class,id)>0))throw new ApiException(409,"工资已有发放或已发布工资条，请按工资更正处理并保留原批次");
        if(kind.key().equals("payroll")&&(jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_batch WHERE payroll_id=? AND status='linked'",Integer.class,id)>0||jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_line l JOIN oa_hr_payroll_item i ON i.id=l.payroll_item_id WHERE i.payroll_id=?",Integer.class,id)>0))throw new ApiException(409,"提成已并入此工资，请先使用作废草稿解除提成关联，再删除工资批次");
        if(kind.key().equals("commission")&&number(row.get("payroll_id"))>0&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",Integer.class,row.get("payroll_id"))>0)throw new ApiException(409,"提成已有实际工资发放，须保留核算及发放历史");
        if(kind.table().equals("oa_finance_record")&&(number(row.get("receipt_id"))>0||row.get("confirm_time")!=null))throw new ApiException(409,"单据已有实际收付款或办理结果，请按财务更正处理");
        if(kind.key().equals("contract")&&number(row.get("effective_version"))>0&&!text(row.get("status")).equals("completed"))throw new ApiException(409,"该合同仍有生效版本，不能把生效合同作为草稿删除，请先办理终止或结案");
    }
    private List<Map<String,Object>> references(BusinessRecordRegistry.Kind kind,Map<String,Object> row){
        return BusinessCleanupScope.raw(()->{
            var refs=new ArrayList<Map<String,Object>>();var seen=new HashSet<String>();long tenant=system.requireCurrentUser().tenantId();
            for(var rel:data.cleanupRelations())if(rel.target().equals(kind.table())&&row.get(rel.targetColumn())!=null&&seen.add(rel.table()+":"+rel.column())){
                var children=data.cleanupRows(rel.table(),rel.column(),row.get(rel.targetColumn()),false,tenant);
                long count=children.stream().filter(child->!rel.table().equals(kind.table())||number(child.get("id"))!=number(row.get("id"))).count();
                if(count>0)refs.add(Map.of("table",rel.table(),"label",DataTableRegistry.describe(rel.table(),"").label(),"count",count));
            }
            return refs;
        });
    }
    private boolean history(BusinessRecordRegistry.Kind kind,Map<String,Object> row){
        for(String key:List.of("workflow_request_id","service_workflow_request_id","lifecycle_request_id","review_request_id","assignment_request_id"))if(number(row.get(key))>0)return true;
        if(row.get("submit_time")!=null||row.get("confirmed_time")!=null||row.get("void_time")!=null)return true;
        long id=number(row.get("id"));String entity=switch(kind.key()){case "statement"->"monthlyStatement";case "salary"->"salary";case "hr-change"->"event";case "project-payroll"->"projectPayrollSource";case "service-form"->"serviceForm";default->kind.key();};
        if(Set.of("job","talent","application").contains(kind.key())&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_event WHERE entity_type=? AND entity_id=?",Integer.class,entity,id)>0)return true;
        if(kind.table().startsWith("oa_finance_")||kind.key().equals("statement"))return jdbc.queryForObject("SELECT COUNT(*) FROM oa_finance_history WHERE entity_type=? AND entity_id=?",Integer.class,kind.key().equals("statement")?"monthlyStatement":Set.of("receivable","collection").contains(kind.key())?kind.key():"record",id)>0;
        if(Set.of("salary","hr-change","attendance","payroll","project-payroll","service-form").contains(kind.key()))return jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_history WHERE entity_type=? AND entity_id=?",Integer.class,entity,id)>0;
        if(kind.key().equals("interview")&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_event WHERE entity_type='application' AND entity_id=? AND event_type LIKE 'interview_%'",Integer.class,row.get("application_id"))>0)return true;
        if(kind.key().equals("commission")&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_commission_history WHERE entity_type='batch' AND entity_id=?",Integer.class,id)>0)return true;
        return kind.key().equals("contract")&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract_history WHERE contract_id=?",Integer.class,id)>0;
    }
    private String version(BusinessRecordRegistry.Kind kind,Map<String,Object> row){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(new TreeMap<>(data.cleanupSnapshot(kind.table(),row))).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new ApiException(500,"生成删除确认版本失败");}}
    @Transactional public Map<String,Object> preview(String key,long id){return plan(BusinessRecordRegistry.kind(key),id,false);}
    private Map<String,Object> plan(BusinessRecordRegistry.Kind kind,long id,boolean lock){
        var row=row(kind,id,lock);authorize(kind,row);idle(kind,row);var refs=references(kind,row);boolean history=BusinessCleanupScope.raw(()->history(kind,row));
        String mode=history||!refs.isEmpty()?"logical":"physical";
        if(kind.key().equals("salary")&&jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_salary_effective WHERE salary_id=?",Integer.class,id)>0)mode="discard_correction";
        return Map.of("kind",kind.key(),"id",id,"label",kind.label(),"mode",mode,"version",version(kind,row),"references",refs,"hasHistory",history);
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.SERIALIZABLE) public Map<String,Object> remove(String key,long id,Map<String,Object> body){
        var target=BusinessRecordRegistry.kind(key);row(target,id,false);
        BusinessCleanupScope.raw(()->jdbc.queryForList("SELECT id FROM "+target.table()+" WHERE id=? FOR UPDATE",id));
        var kind=BusinessRecordRegistry.kind(key);var plan=plan(kind,id,true);var row=row(kind,id,true);
        if(!Objects.equals(body.get("version"),plan.get("version"))||!Objects.equals(body.get("mode"),plan.get("mode")))throw new ApiException(409,"记录或关联情况已变化，请重新预览确认删除");
        long owner=creator(kind,row),tenant=system.requireCurrentUser().tenantId();String state=text(row.get(kind.state())),mode=text(plan.get("mode"));
        BusinessCleanupScope.raw(()->{
            if(mode.equals("physical"))data.cleanupDelete(kind.table(),row);
            else if(mode.equals("discard_correction"))restoreSalary(id,row);
            else{
                jdbc.update("INSERT INTO sys_business_record_archive(table_name,record_id,tenant_id,original_status,operator_id) VALUES(?,?,?,?,?)",kind.table(),String.valueOf(id),tenant,state,AuthContext.userId());
                if(data.cleanupTable(kind.table()).columns().contains("archive_active_slot"))jdbc.update("UPDATE "+kind.table()+" SET archive_active_slot=NULL WHERE id=?",id);
                if(kind.key().equals("payroll"))jdbc.update("UPDATE oa_hr_payroll SET regular_key=NULL WHERE id=?",id);
                if(kind.key().equals("commission"))jdbc.update("UPDATE oa_commission_batch SET status='void',revision=revision+1 WHERE id=?",id);
                if(kind.key().equals("job"))jdbc.update("UPDATE oa_recruit_job SET status='deleted',revision=revision+1 WHERE id=?",id);
            }
            jdbc.update("INSERT INTO sys_business_record_deletion_history(tenant_id,kind,table_name,record_id,mode,creator_user_id,operator_id,original_status,details_json) VALUES(?,?,?,?,?,?,?,?,?)",tenant,key,kind.table(),id,mode,owner>0?owner:null,AuthContext.userId(),state,encode(plan));
            return null;
        });cleanup.invalidateCatalog(tenant);return plan;
    }
    private void restoreSalary(long id,Map<String,Object> row){
        var snapshots=jdbc.queryForList("SELECT snapshot_json FROM oa_hr_salary_effective WHERE salary_id=?",id);if(snapshots.isEmpty())throw new ApiException(409,"原生效薪资版本已变化，请刷新");
        try{var snapshot=json.readValue(text(snapshots.get(0).get("snapshot_json")),Map.class);
            jdbc.update("UPDATE oa_hr_salary SET pay_type=?,base_amount=?,allowance=?,reason=?,status='confirmed',workflow_request_id=NULL,revision=revision+1 WHERE id=?",snapshot.get("payType"),snapshot.get("baseAmount"),snapshot.get("allowance"),snapshot.get("reason"),id);jdbc.update("DELETE FROM oa_hr_salary_effective WHERE salary_id=?",id);
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new ApiException(409,"原生效薪资快照异常，请核对历史");}
    }
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new ApiException(500,"保存删除历史失败");}}
}
