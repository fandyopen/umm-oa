package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.workflow.ApprovalWorkOrderService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;

import static com.seal.oa.system.ProjectDeletionPlan.s;

@Service
public class ProjectDeletionService {
    static final String PAGE="project-tree", HANDOVER_PAGE="handover-tree";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SystemService system;
    private final CustomerCleanupGate gate;
    private final TransactionTemplate transaction;
    private final ObjectProvider<RecruitmentService> recruitment;

    private final ObjectProvider<ApprovalWorkOrderService> approvals;

    public ProjectDeletionService(JdbcTemplate jdbc,ObjectMapper json,SystemService system,CustomerCleanupGate gate,
            PlatformTransactionManager manager,ObjectProvider<RecruitmentService> recruitment,ObjectProvider<ApprovalWorkOrderService> approvals) {
        this.jdbc=jdbc; this.json=json; this.system=system; this.gate=gate;
        this.recruitment=recruitment; this.approvals=approvals;
        transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }
    private SystemService.UserAccount admin() {
        var user=system.requireCurrentUser();
        if(!system.isSuperAdminIdentity(user.userId()))throw new ApiException(403,"仅超级管理员可清理项目及关联业务");
        return user;
    }
    private String encode(Object value){
        try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}
    }
    private Map<String,String> markers(ProjectDeletionPlan plan){
        var result=new TreeMap<String,String>();
        for(var row:jdbc.queryForList("SELECT table_name,record_id,cleanup_id FROM sys_business_deleted_record WHERE tenant_id=?",plan.tenant)){
            String table=s(row.get("table_name")),id=s(row.get("record_id"));
            if(plan.owns(table,id))result.put(table+":"+id,s(row.get("cleanup_id")));
        }
        return result;
    }
    private String signature(ProjectDeletionPlan plan,Map<String,String> markers){
        try{
            var digest=MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(List.of(plan.tables,plan.sharedBatches,plan.sharedItems,plan.sharedReceipts,markers))));
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    private List<Map<String,Object>> counts(ProjectDeletionPlan plan){
        return plan.tables.entrySet().stream().map(entry->Map.<String,Object>of("table",entry.getKey(),
            "label",DataTableRegistry.describe(entry.getKey(),"").label(),"count",entry.getValue().size())).toList();
    }
    private <T>T write(Supplier<T> action){
        return gate.exclusive(()->transaction.execute(status->BusinessCleanupScope.raw(action)));
    }
    public Map<String,Object> preview(long project){
        return preview(project,false);
    }
    public Map<String,Object> preview(long project,boolean handover){
        var user=admin();
        return BusinessCleanupScope.raw(()->{
            var plan=new ProjectDeletionPlan(jdbc,json,user.tenantId(),project,handover);
            var hidden=markers(plan);
            var preview=new LinkedHashMap<String,Object>(Map.of(handover?"handoverId":"projectId",project,"name",plan.root.get("name"),"code",plan.root.get("code"),
                    "tables",counts(plan),"total",plan.tables.values().stream().mapToInt(Map::size).sum(),
                    "signature",signature(plan,hidden),"hidden",hidden.containsKey((handover?"oa_project_handover:":"oa_delivery_project:")+project),
                    "sharedReceipts",plan.sharedReceipts.size(),"sharedPayrollItems",plan.sharedItems.size(),"sharedCommissionBatches",plan.sharedBatches.size()));
            if(handover) {
                preview.put("versions",plan.rows("oa_project_handover").size());
                preview.put("projects",plan.rows("oa_delivery_project").stream().map(r->
                        Map.of("id",r.get("id"),"name",r.get("name"),"code",r.get("code"))).toList());
            }
            return preview;
        });
    }
    public Map<String,Object> execute(long project,Map<String,Object> body){
        return execute(project,body,false);
    }
    public Map<String,Object> execute(long project,Map<String,Object> body,boolean handover){
        var user=admin();
        String mode=s(body.get("mode"));
        if(!Set.of("soft","physical").contains(mode))throw new ApiException(400,"请选择删除方式");
        return write(()->{
            var plan=new ProjectDeletionPlan(jdbc,json,user.tenantId(),project,handover);
            var hidden=markers(plan);
            if(!signature(plan,hidden).equals(body.get("signature")))throw new ApiException(409,"关联数据已变化，请重新预览");
            boolean physical=mode.equals("physical");
            if((physical || handover)&&!plan.root.get("code").equals(body.get("code")))
                throw new ApiException(400,handover?"请输入正确的交接单确认编号":"请输入正确的项目编号");
            String prior=hidden.get((handover?"oa_project_handover:":"oa_delivery_project:")+project);
            if(!physical && prior!=null)throw new ApiException(409,"此记录已经软删除");
            if(handover && hidden.values().stream().anyMatch(op->!op.equals(prior)))
                throw new ApiException(409,"部分数据已被其他清理批次隐藏，请先恢复相关批次后重新预览");
            if(!handover && prior!=null && jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_cleanup_history WHERE id=? AND tenant_id=? AND page_key=?",Integer.class,prior,user.tenantId(),HANDOVER_PAGE)>0)
                throw new ApiException(409,"项目随交接单整批隐藏，请通过交接单清理记录操作");
            String operation=UUID.randomUUID().toString();
            var result=new LinkedHashMap<String,Object>();
            result.put(handover?"handoverId":"projectId",project); if(handover)result.put("projectIds",plan.projects); result.put("code",plan.root.get("code")); result.put("tables",counts(plan));
            String title=(handover?"交接单删除 · ":"项目删除 · ")+plan.root.get("name");
            if(title.codePointCount(0,title.length())>200)title=title.substring(0,title.offsetByCodePoints(0,200));
            jdbc.update("INSERT INTO sys_business_cleanup_history(id,tenant_id,page_key,page_title,operation,operator_id,operator_name,result_json) VALUES(?,?,?,?,?,?,?,?)",
                    operation,user.tenantId(),handover?HANDOVER_PAGE:PAGE,title,mode,user.userId(),user.username(),"{}");
            for(var batch:plan.sharedBatches.values()){
                boolean changed=plan.rows("oa_commission_line").stream().anyMatch(line->s(batch.get("id")).equals(s(line.get("batch_id")))
                        && !hidden.containsKey("oa_commission_line:"+line.get("id")));
                if(changed)cancelPending(batch.get("workflow_request_id"));
            }
            result.put("sharedPayrollDeltas",adjustPayroll(plan,hidden));
            int changed=0;
            if(physical){
                pruneSharedBatchScopes(plan);
                changed=erase(plan);
            }else{
                for(var entry:plan.tables.entrySet())for(String id:entry.getValue().keySet()){
                    if(hidden.containsKey(entry.getKey()+":"+id))continue;
                    changed+=jdbc.update("INSERT INTO sys_business_deleted_record(table_name,record_id,tenant_id,cleanup_id) VALUES(?,?,?,?)",entry.getKey(),id,plan.tenant,operation);
                }
            }
            if (!physical) PayrollMonthKeys.release(jdbc, operation);
            result.put("physicalDeleted",physical?changed:0);result.put("softDeleted",physical?0:changed);
            jdbc.update("UPDATE sys_business_cleanup_history SET result_json=? WHERE id=?",encode(result),operation);
            refresh(plan);
            return result;
        });
    }

    private record PayrollDelta(BigDecimal commission,BigDecimal adjustment){
        PayrollDelta plus(PayrollDelta other){return new PayrollDelta(commission.add(other.commission),adjustment.add(other.adjustment));}
        PayrollDelta negate(){return new PayrollDelta(commission.negate(),adjustment.negate());}
    }
    private Map<String,PayrollDelta> adjustPayroll(ProjectDeletionPlan plan,Map<String,String> hidden){
        var deltas=new TreeMap<String,PayrollDelta>();
        for(String item:plan.sharedItems.keySet()){
            if(alreadyPaid(item))continue;
            var totals=new TreeMap<String,BigDecimal>();
            var removed=new TreeMap<String,BigDecimal>();
            // Regular payroll stores positive commissions and negative adjustments separately per commission batch.
            var visibleLines=BusinessCleanupScope.business(()->jdbc.queryForList(
                    "SELECT id,batch_id,amount FROM oa_commission_line WHERE payroll_item_id=?",item));
            for(var line:visibleLines){
                String id=s(line.get("id")), batch=s(line.get("batch_id"));
                BigDecimal amount=new BigDecimal(s(line.get("amount")));
                totals.merge(batch,amount,BigDecimal::add);
                if(plan.owns("oa_commission_line",id) && !hidden.containsKey("oa_commission_line:"+id))
                    removed.merge(batch,amount,BigDecimal::add);
            }
            for(var entry:removed.entrySet()){
                BigDecimal before=totals.get(entry.getKey()), after=before.subtract(entry.getValue());
                var delta=new PayrollDelta(before.max(BigDecimal.ZERO).subtract(after.max(BigDecimal.ZERO)),
                        before.min(BigDecimal.ZERO).subtract(after.min(BigDecimal.ZERO)));
                deltas.merge(item,delta,PayrollDelta::plus);
            }
        }
        deltas.forEach((id,delta)->applyDelta(id,delta.negate()));
        return deltas;
    }
    private boolean alreadyPaid(String item){
        return jdbc.queryForObject("SELECT COUNT(*) FROM oa_hr_payment WHERE item_id=? AND status='paid'",Integer.class,item)>0;
    }
    private void applyDelta(String item,PayrollDelta delta){
        var pending=jdbc.queryForList("SELECT p.workflow_request_id FROM oa_hr_payroll p JOIN oa_hr_payroll_item i ON i.payroll_id=p.id WHERE i.id=?",item);
        for(var row:pending)cancelPending(row.get("workflow_request_id"));
        BigDecimal net=delta.commission.add(delta.adjustment);
        if(jdbc.update("UPDATE oa_hr_payroll_item SET commission=commission+?,adjustment=adjustment+?,gross_amount=gross_amount+?,net_amount=net_amount+?,verified=0 WHERE id=?",
                delta.commission,delta.adjustment,net,net,item)!=1)
            throw new ApiException(409,"共享工资明细已变化，请重新核对");
        jdbc.update("UPDATE oa_hr_payroll SET revision=revision+1,published=0,status='draft',workflow_request_id=NULL WHERE id=(SELECT payroll_id FROM oa_hr_payroll_item WHERE id=?)",item);
    }
    private void cancelPending(Object request){
        if(request==null)return;
        var instances=jdbc.queryForList("SELECT process_instance_id FROM oa_workflow_request WHERE id=? AND tenant_id=? AND status='running'",
                String.class,request,admin().tenantId());
        for(String instance:instances)
            approvals.getObject().cancelAsAdmin(admin(),instance,Map.of("reason","项目关联数据已变化，请重新核对并提交"));
    }
    private void pruneSharedBatchScopes(ProjectDeletionPlan plan){
        var removed=plan.values("oa_commission_attribution","id");
        for(var batch:plan.sharedBatches.values()){
            var remaining=new ArrayList<Object>();
            var scope=plan.tree(batch.get("scope_json"));
            scope.forEach(node->{if(!removed.contains(node.asText()))remaining.add(node);});
            if(remaining.size()!=scope.size())jdbc.update("UPDATE oa_commission_batch SET scope_json=?,revision=revision+1 WHERE id=?",encode(remaining),batch.get("id"));
        }
    }
    private static final List<String> DELETE_ORDER=List.of(
        "oa_mobile_message_read","oa_todo","oa_business_notice_issue","oa_business_notice","oa_workflow_action_submission",
        "oa_workflow_cancellation","oa_approval_decision","oa_process_task","oa_process_instance",
        "oa_hr_history","oa_commission_history","oa_finance_history","oa_hr_handover","oa_recruit_event","oa_recruit_approval",
        "oa_project_form_employee","oa_project_service_form","oa_project_payroll_source","oa_project_recruit_entry",
        "oa_project_space_file","oa_delivery_project_event","oa_delivery_project_member","oa_delivery_project_job","oa_project_handover_link",
        "oa_project_employee","oa_project_event_node","oa_project_monthly_fulfillment","oa_project_cost_estimate","oa_project_commission_selection",
        "oa_commission_adjustment","oa_commission_line","oa_commission_review","oa_commission_statement_basis","oa_commission_allocation","oa_commission_batch",
        "oa_commission_attribution","oa_commission_plan","oa_hr_payment","oa_hr_attachment","oa_hr_payroll_item","oa_hr_payroll",
        "oa_finance_collection","oa_finance_record","oa_crm_contract_receipt","oa_finance_receivable","oa_crm_contract_monthly_settlement",
        "oa_recruit_interview","oa_recruit_exception","oa_recruit_replacement","oa_recruit_guarantee_handling","oa_recruit_attachment",
        "oa_recruit_version","oa_recruit_application","oa_recruit_job","oa_form_submission","biz_record","oa_workflow_request","oa_project_handover","oa_delivery_project");
    private int erase(ProjectDeletionPlan plan){
        if(!DELETE_ORDER.containsAll(plan.tables.keySet()))throw new IllegalStateException("项目删除顺序缺少关联表");
        // Older installations had ON DELETE CASCADE on the source handover's legacy origin.
        for(long project:plan.projects)
            jdbc.update("UPDATE oa_project_handover SET project_id=NULL WHERE project_id=? AND tenant_id=?",project,plan.tenant);
        int count=0;
        for(String table:DELETE_ORDER){
            var fields=BusinessCleanupSql.recordKeys(table);
            String where=String.join("=? AND ",fields)+"=?";
            for(var row:plan.rows(table)){
                if(jdbc.update("DELETE FROM "+table+" WHERE "+where,fields.stream().map(row::get).toArray())!=1)
                    throw new ApiException(409,"关联数据已变化，删除已回滚");
                String id=ProjectDeletionPlan.key(table,row);
                jdbc.update("DELETE FROM sys_business_deleted_record WHERE tenant_id=? AND table_name=? AND record_id=?",plan.tenant,table,id);
                if(BusinessRecordRegistry.TABLES.contains(table)){
                    jdbc.update("DELETE FROM sys_business_record_archive WHERE tenant_id=? AND table_name=? AND record_id=?",plan.tenant,table,id);
                    jdbc.update("DELETE FROM sys_business_record_creator WHERE tenant_id=? AND table_name=? AND record_id=?",plan.tenant,table,id);
                }
                count++;
            }
        }
        return count;
    }
    private com.fasterxml.jackson.databind.JsonNode planResult(Object raw) {
        try {return json.readTree(s(raw));}
        catch(Exception e){throw new ApiException(409,"无法核对原清理记录");}
    }
    public Map<String,Object> restore(String operation){
        var user=admin();
        return write(()->{
            var histories=jdbc.queryForList("SELECT result_json,page_key FROM sys_business_cleanup_history WHERE id=? AND page_key IN (?,?) AND tenant_id=? AND operation='soft' FOR UPDATE",operation,PAGE,HANDOVER_PAGE,user.tenantId());
            if(histories.isEmpty())throw new ApiException(404,"删除记录不存在");
            boolean handover=HANDOVER_PAGE.equals(histories.get(0).get("page_key"));
            var result=planResult(histories.get(0).get("result_json"));
            long rootId=result.path(handover?"handoverId":"projectId").asLong();
            var markers=jdbc.queryForList("SELECT table_name,record_id FROM sys_business_deleted_record WHERE cleanup_id=? AND tenant_id=?",operation,user.tenantId());
            if(markers.stream().noneMatch(r->(handover?"oa_project_handover":"oa_delivery_project").equals(r.get("table_name")) && s(rootId).equals(s(r.get("record_id")))))
                throw new ApiException(409,"记录已恢复或已物理删除");
            var plan=new ProjectDeletionPlan(jdbc,json,user.tenantId(),rootId,handover);
            if(markers.stream().anyMatch(r->!plan.owns(s(r.get("table_name")),r.get("record_id"))))throw new ApiException(409,"部分业务归属已变化，无法整批恢复");
            for(String table:List.of("oa_merchant","oa_crm_contract")){
                Object parent=plan.root.get(table.equals("oa_merchant")?"customer_id":"contract_id");
                int visible=BusinessCleanupScope.business(()->jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE id=?",Integer.class,parent));
                if(visible!=1)throw new ApiException(409,"请先恢复关联客户及合同");
            }
            if(handover && plan.tables.values().stream().mapToInt(Map::size).sum()!=markers.size())
                throw new ApiException(409,"交接单关联范围已变化，无法整批恢复");
            if(result.path("softDeleted").asInt()!=markers.size())throw new ApiException(409,"部分关联记录已单独清理，无法整批恢复");
            var deltas=result.path("sharedPayrollDeltas").fields();
            while(deltas.hasNext()){
                var item=deltas.next();
                if(alreadyPaid(item.getKey()))throw new ApiException(409,"共享工资已在删除后发放，请先核对该工资项");
                applyDelta(item.getKey(),new PayrollDelta(item.getValue().path("commission").decimalValue(),item.getValue().path("adjustment").decimalValue()));
            }
            PayrollMonthKeys.restore(jdbc, operation);
            int count=jdbc.update("DELETE FROM sys_business_deleted_record WHERE cleanup_id=? AND tenant_id=?",operation,user.tenantId());
            refresh(plan);
            return Map.of("restored",count);
        });
    }
    private void refresh(ProjectDeletionPlan plan){
        long customer=((Number)plan.root.get("customer_id")).longValue();
        BusinessCleanupScope.business(()->{
            if(!plan.rows("oa_recruit_job").isEmpty())recruitment.getObject().syncCustomer(customer);
            if(!plan.rows("oa_crm_contract_receipt").isEmpty())
                jdbc.update("""
                    UPDATE oa_merchant SET received_amount=(SELECT COALESCE(SUM(r.amount),0) FROM oa_crm_contract_receipt r
                        JOIN oa_crm_contract c ON c.id=r.contract_id WHERE c.customer_id=?),
                    last_payment_date=(SELECT MAX(r.receipt_date) FROM oa_crm_contract_receipt r
                        JOIN oa_crm_contract c ON c.id=r.contract_id WHERE c.customer_id=? AND r.amount>0)
                    WHERE id=? AND tenant_id=?
                    """,customer,customer,customer,plan.tenant);
            return null;
        });
    }
}
