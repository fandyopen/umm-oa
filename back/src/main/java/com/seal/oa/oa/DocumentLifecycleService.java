package com.seal.oa.oa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.*;
import com.seal.oa.delivery.DeliveryProjectService;
import com.seal.oa.system.SystemService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Transactional voiding of unexecuted documents; history and all original foreign keys survive. */
@Service
public class DocumentLifecycleService {
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final ObjectProvider<CustomerFinanceService> finance;
    private final ObjectProvider<DeliveryProjectService> projects;
    private final ObjectMapper mapper;
    private final ObjectProvider<com.seal.oa.workflow.ApprovalWorkOrderService> workOrders;
    public DocumentLifecycleService(JdbcTemplate jdbc,SystemService system,ObjectProvider<CustomerFinanceService> finance,ObjectProvider<DeliveryProjectService> projects,ObjectMapper mapper,ObjectProvider<com.seal.oa.workflow.ApprovalWorkOrderService> workOrders){this.jdbc=jdbc;this.system=system;this.finance=finance;this.projects=projects;this.mapper=mapper;this.workOrders=workOrders;}
    private static String text(Object v){return v==null?"":String.valueOf(v);}
    private static long id(Object v){return v==null||text(v).isBlank()?0:Long.parseLong(text(v));}
    private List<Map<String,Object>> rows(String sql,Object...args){return JdbcMaps.camelCase(jdbc.queryForList(sql,args));}
    private Map<String,Object> one(String sql,Object...args){var rows=rows(sql,args);if(rows.isEmpty())throw new ApiException(404,"单据不存在");return rows.get(0);}
    private long count(String sql,Object...args){return jdbc.queryForObject(sql,Long.class,args);}
    private String table(String type){return switch(type){case "service-form"->"oa_project_service_form";case "statement"->"oa_crm_contract_monthly_settlement";case "record"->"oa_finance_record";case "payroll"->"oa_hr_payroll";default->throw new ApiException(400,"不支持的单据类型");};}
    private long module(String type){return type.equals("service-form")?341802:type.equals("payroll")?341409:341400;}
    private String action(String type){return switch(type){case "service-form"->"service_void";case "statement"->"statement_void";case "payroll"->"void_project";default->"void";};}
    private boolean allowed(String type){return system.hasModuleAccess(AuthContext.userId(),module(type))&&system.hasModuleAction(AuthContext.userId(),module(type),action(type));}
    private void require(String type){if(!allowed(type))throw new ApiException(403,"未授权该单据的作废权限，请在模块管理单独配置");}
    private void access(String type,long document){
        switch(type){
            case "service-form"->{var f=one("SELECT * FROM oa_project_service_form WHERE id=?",document);projects.getObject().workforceProject(id(f.get("projectId")));}
            case "statement"->finance.getObject().monthlyStatementDetail(document);
            case "record"->finance.getObject().detail(document);
            default->throw new ApiException(400,"不支持的单据类型");
        }
    }
    private String label(String type){return switch(type){case "service-form"->"服务表单";case "statement"->"客户账单";case "payroll"->"项目工资";default->"财务申请";};}
    private String path(String type,Map<String,Object> row){return switch(type){
        case "service-form"->"/delivery/projects?projectId="+row.get("projectId")+"&tab=workforce&formId="+row.get("id");
        case "statement"->"/finance/statements?statementId="+row.get("id");
        case "payroll"->"/finance/payroll?payrollId="+row.get("id");
        default->"/finance/"+switch(text(row.get("recordType"))){case "invoice"->"invoice";case "receipt"->"receipt";case "refund"->"refund";case "cost"->"cost";default->"adjustment";}+"?recordId="+row.get("id");
    };}
    private void entry(List<Map<String,Object>> entries,String type,Map<String,Object> row,boolean root){
        var e=new LinkedHashMap<String,Object>();e.put("type",type);e.put("id",row.get("id"));e.put("title",label(type)+" #"+row.get("id"));e.put("status",row.get("status"));e.put("revision",row.getOrDefault("revision",0));e.put("path",path(type,row));e.put("root",root);entries.add(e);
    }
    private void block(List<Map<String,Object>> entries,List<String> blocked,String reason){blocked.add(reason);if(!entries.isEmpty())entries.get(entries.size()-1).put("blockedReason",reason);}
    @Transactional(readOnly=true)
    public Map<String,Object> preview(String type,long document){access(type,document);require(type);return plan(type,document,false);}
    private Map<String,Object> plan(String type,long document,boolean lock){
        var root=one("SELECT * FROM "+table(type)+" WHERE id=?"+(lock?" FOR UPDATE":""),document);
        var entries=new ArrayList<Map<String,Object>>();var blocked=new ArrayList<String>();
        entry(entries,type,root,true);
        if(!Set.of("draft","rejected","active","completed","approved").contains(text(root.get("status"))))block(entries,blocked,"当前单据不能作废；审批中请先撤回或由审批人退回");
        if(type.equals("service-form")){
            if(id(root.get("payrollId"))>0){
                var wage=one("SELECT * FROM oa_hr_payroll WHERE id=?"+(lock?" FOR UPDATE":""),root.get("payrollId"));
                if(!"void".equals(wage.get("status"))){
                    entry(entries,"payroll",wage,false);
                    if(!allowed("payroll"))block(entries,blocked,"工资 #"+wage.get("id")+"：未授权“作废未发放项目工资”");
                    if(!"project".equals(wage.get("batchType"))||!text(root.get("id")).equals(text(object(wage.get("rulesJson")).get("serviceFormId"))))block(entries,blocked,"工资与服务表单来源不一致，请核实关联");
                    if(!Set.of("draft","rejected","approved").contains(text(wage.get("status"))))block(entries,blocked,"工资 #"+wage.get("id")+"：审批中或已经合并，请先处理工资流程");
                    if(id(wage.get("published"))>0)block(entries,blocked,"工资 #"+wage.get("id")+"：已发布工资条，请先撤回发布或按工资更正处理");
                    if(count("SELECT COUNT(*) FROM oa_hr_payment p JOIN oa_hr_payroll_item i ON i.id=p.item_id WHERE i.payroll_id=? AND p.status='paid'",wage.get("id"))>0)block(entries,blocked,"工资 #"+wage.get("id")+"：已有实际发放，请使用补发或差额更正");
                    if(id(wage.get("mergedIntoPayrollId"))>0||count("SELECT COUNT(*) FROM oa_commission_line l JOIN oa_hr_payroll_item i ON i.id=l.payroll_item_id WHERE i.payroll_id=?",wage.get("id"))>0)block(entries,blocked,"工资 #"+wage.get("id")+"：存在合并或提成关联，请先处理关联工资");
                }
            }
            if(id(root.get("statementId"))>0)statement(one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?"+(lock?" FOR UPDATE":""),root.get("statementId")),entries,blocked,lock,false);
        }else if(type.equals("statement"))statement(root,entries,blocked,lock,true);
        else record(root,entries,blocked,true);
        String token=entries.stream().map(e->e.get("type")+":"+e.get("id")+":"+e.get("revision")+":"+e.get("status")).reduce("",(a,b)->a+"|"+b);
        String rebuildReason=rebuildReason(type,root);
        return Map.of("type",type,"id",document,"revision",root.get("revision"),"entries",entries,"blockedReasons",blocked,"canVoid",blocked.isEmpty(),"requiresCascade",entries.size()>1,"stateToken",token,"canRebuild",rebuildReason.isEmpty(),"rebuildBlockedReason",rebuildReason);
    }
    private void statement(Map<String,Object> bill,List<Map<String,Object>> entries,List<String> blocked,boolean lock,boolean root){
        if("void".equals(bill.get("status")))return;
        if(!root)entry(entries,"statement",bill,false);
        if(!allowed("statement"))block(entries,blocked,"账单 #"+bill.get("id")+"：未授权“作废客户账单”");
        if(!Set.of("active","draft","rejected").contains(text(bill.get("status"))))block(entries,blocked,"账单当前状态不允许作废");
        if(bill.get("reconciledAt")!=null)block(entries,blocked,"账单 #"+bill.get("id")+"：已经财务核对，请先完成财务更正");
        if(count("SELECT COUNT(*) FROM oa_crm_contract_receipt WHERE contract_id=? AND term_key=?",bill.get("contractId"),bill.get("termKey"))>0)block(entries,blocked,"账单 #"+bill.get("id")+"：已有实际回款，请使用退款或冲销处理");
        if(count("SELECT COUNT(*) FROM oa_commission_line l JOIN oa_commission_attribution a ON a.id=l.attribution_id JOIN oa_commission_batch b ON b.id=l.batch_id WHERE a.contract_id=? AND a.term_key=? AND b.status NOT IN ('void','superseded')",bill.get("contractId"),bill.get("termKey"))>0)block(entries,blocked,"账单 #"+bill.get("id")+"：已被提成核算引用，请先处理提成更正");
        for(var r:rows("SELECT * FROM oa_finance_record WHERE contract_id=? AND term_key=? AND status<>'void' ORDER BY id"+(lock?" FOR UPDATE":""),bill.get("contractId"),bill.get("termKey"))){entry(entries,"record",r,false);record(r,entries,blocked,false);}
    }
    private void record(Map<String,Object> r,List<Map<String,Object>> entries,List<String> blocked,boolean root){
        if(!allowed("record"))block(entries,blocked,"财务申请 #"+r.get("id")+"：未授权“作废财务记录”");
        if(!Set.of("draft","rejected","approved").contains(text(r.get("status"))))block(entries,blocked,"财务申请 #"+r.get("id")+"：审批中请先撤回；已实际办理请按红冲、退款或冲销处理");
        if(id(r.get("receiptId"))>0||r.get("confirmTime")!=null)block(entries,blocked,"财务申请 #"+r.get("id")+"：存在实际办理结果，不能直接作废");
    }
    /** All writers of linked bills lock the source form before the contract. */
    private void lockRoot(String type,long document){
        var root=one("SELECT * FROM "+table(type)+" WHERE id=?",document);
        long form=type.equals("service-form")?document:type.equals("statement")?id(root.get("sourceFormId")):0;
        if(form>0){var f=one("SELECT * FROM oa_project_service_form WHERE id=?",form);one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",f.get("projectId"));one("SELECT id FROM oa_project_service_form WHERE id=? FOR UPDATE",form);}
        long contract=type.equals("service-form")?id(one("SELECT contract_id FROM oa_delivery_project WHERE id=?",root.get("projectId")).get("contractId")):id(root.get("contractId"));
        if(contract>0)one("SELECT id FROM oa_crm_contract WHERE id=? FOR UPDATE",contract);
    }
    @Transactional
    public Map<String,Object> execute(String type,long document,Map<String,Object> body){
        access(type,document);require(type);lockRoot(type,document);
        var plan=plan(type,document,true);
        if(!body.containsKey("revision")||id(body.get("revision"))!=id(plan.get("revision")))throw new ApiException(409,"单据已变化，请重新预览");
        if(body.containsKey("stateToken")&&!text(body.get("stateToken")).equals(plan.get("stateToken")))throw new ApiException(409,"关联单据已变化，请重新预览作废影响");
        if(!Boolean.TRUE.equals(plan.get("canVoid")))throw new ApiException(409,String.join("；",(List<String>)plan.get("blockedReasons")));
        if(Boolean.TRUE.equals(plan.get("requiresCascade"))&&!Boolean.TRUE.equals(body.get("cascade")))throw new ApiException(409,"请先预览并确认一并作废关联单据");
        String reason=text(body.get("reason")).trim();if(reason.length()>1000)throw new ApiException(400,"作废原因不能超过1000字");
        var root=one("SELECT * FROM "+table(type)+" WHERE id=?",document);
        boolean rebuild=Boolean.TRUE.equals(body.get("rebuild"));
        if(rebuild&&!Boolean.TRUE.equals(plan.get("canRebuild")))throw new ApiException(409,text(plan.get("rebuildBlockedReason")));
        var entries=new ArrayList<>((List<Map<String,Object>>)plan.get("entries"));Collections.reverse(entries);
        for(var e:entries){String kind=text(e.get("type"));long key=id(e.get("id"));
            jdbc.update("UPDATE "+table(kind)+" SET status='void',void_by=?,void_time=CURRENT_TIMESTAMP,void_reason=?,revision=revision+1 WHERE id=?",AuthContext.userId(),reason,key);
            if(kind.equals("statement")){
                var b=one("SELECT * FROM oa_crm_contract_monthly_settlement WHERE id=?",key);
                jdbc.update("UPDATE oa_finance_collection SET status='closed' WHERE contract_id=? AND term_key=? AND status='open'",b.get("contractId"),b.get("termKey"));
                finance.getObject().syncAfterDocumentVoid(id(b.get("contractId")));
                if(!type.equals("service-form"))jdbc.update("UPDATE oa_project_service_form SET statement_id=NULL,revision=revision+1 WHERE statement_id=?",key);
            }
            if(kind.equals("payroll"))jdbc.update("UPDATE oa_todo SET status='cancelled' WHERE task_id=? AND status='todo'","hr-payroll-"+key);
            if(kind.equals("record"))finance.getObject().syncAfterRecordVoid(key);
            if(kind.equals("service-form"))for(String task:List.of("project-form-"+key,"project-form-return-"+key))jdbc.update("UPDATE oa_todo SET status='cancelled' WHERE task_id=? AND status='todo'",task);
            audit(kind,key,"作废单据",Map.of("rootType",type,"rootId",document,"reason",reason));
        }
        long replacement=rebuild?cloneDraft(type,root):0;
        if(replacement>0)audit(type,document,"作废后重新新建",Map.of("replacementId",replacement));
        if(id(root.get("contractId"))>0)finance.getObject().syncAfterDocumentVoid(id(root.get("contractId")));
        return Map.of("id",document,"status","void","replacementId",replacement,"voidedCount",entries.size());
    }
    private long cloneDraft(String type,Map<String,Object> root){
        long previous=id(root.get("id"));int version=((Number)root.get("documentVersion")).intValue()+1;
        var values=new LinkedHashMap<String,Object>();
        String fields=switch(type){
            case "service-form"->"project_id,service_month,settlement_template,contract_version,details_json";
            case "statement"->"contract_id,project_id,settlement_template,settlement_details_json,service_month,amount,due_date,commissionable_amount,service_fee_amount,direct_cost_amount,gross_margin,invoice_type,tax_method,statement_attachment,statement_summary,source_form_id,source_snapshot_json";
            default->"record_type,customer_id,contract_id,term_key,receivable_id,job_id,project_name,original_receipt_id,original_record_id,amount,business_date,category,payee,channel,invoice_title,tax_no,reason,remark,attachment";
        };
        for(String field:fields.split(","))values.put(field,root.get(camel(field)));
        values.put("status","draft");values.put("previous_id",previous);values.put("document_version",version);
        values.put("create_by",type.equals("service-form")?AuthContext.userId():AuthContext.username());
        if(type.equals("record")){values.put("create_token",UUID.randomUUID().toString());values.put("create_user_id",AuthContext.userId());}
        if(type.equals("statement"))values.put("term_key",text(root.get("termKey")).replaceFirst("-v\\d+$","")+"-v"+version);
        long result=JdbcGeneratedKeys.insert(jdbc,"INSERT INTO "+table(type)+"("+String.join(",",values.keySet())+") VALUES("+String.join(",",Collections.nCopies(values.size(),"?"))+")","新建单据失败",values.values().toArray());
        if(type.equals("statement")&&id(root.get("sourceFormId"))>0)jdbc.update("UPDATE oa_project_service_form SET statement_id=?,revision=revision+1 WHERE id=? AND status IN ('active','completed')",result,root.get("sourceFormId"));
        audit(type,result,"由作废单据复制新草稿",Map.of("previousId",previous,"version",version));return result;
    }
    private String camel(String key){var b=new StringBuilder();boolean upper=false;for(char c:key.toCharArray()){if(c=='_')upper=true;else{b.append(upper?Character.toUpperCase(c):c);upper=false;}}return b.toString();}
    private String rebuildReason(String type,Map<String,Object> root){
        String add=type.equals("service-form")?"service_followup":"add";
        if(!system.hasModuleAction(AuthContext.userId(),module(type),add))return "没有重新新建权限，可以仅作废原单";
        if(type.equals("service-form")){
            var p=one("SELECT p.*,c.status AS contract_status,c.deleted AS contract_deleted FROM oa_delivery_project p JOIN oa_crm_contract c ON c.id=p.contract_id WHERE p.id=?",root.get("projectId"));
            if(Set.of("paused","completed","cancelled").contains(text(p.get("status")))||id(p.get("managerUserId"))==0||!"active".equals(p.get("contractStatus"))||id(p.get("contractDeleted"))!=0)return "项目或合同已暂停、结束或未指定项目负责人，不能重新新建服务表单";
        }
        if(type.equals("statement")){
            var c=one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",root.get("contractId"));
            if(!"active".equals(c.get("status"))||id(c.get("deleted"))!=0)return "合同已结束或失效，不能重新新建账单";
            if(id(root.get("sourceFormId"))>0&&!Set.of("active","completed").contains(text(one("SELECT status FROM oa_project_service_form WHERE id=?",root.get("sourceFormId")).get("status"))))return "来源服务表单已失效，请审批新表单后重新生成客户账单";
        }
        return "";
    }
    public Map<String,Object> withdrawalInfo(Object request){
        if(id(request)==0)return Map.of("canWithdraw",false);
        var instances=rows("SELECT * FROM oa_process_instance WHERE business_type='workflowAction' AND business_id=? AND tenant_id=? AND status='running' ORDER BY start_time DESC",request,system.requireCurrentUser().tenantId());
        if(instances.isEmpty())return Map.of("canWithdraw",false);
        var i=instances.get(0);boolean owner=id(i.get("starterId"))==AuthContext.userId()||system.isSuperAdminIdentity(AuthContext.userId());
        boolean untouched=count("SELECT COUNT(*) FROM oa_process_task WHERE instance_id=? AND status='done'",i.get("id"))==0&&count("SELECT COUNT(*) FROM oa_approval_decision WHERE instance_id=?",i.get("id"))==0;
        return Map.of("canWithdraw",owner&&untouched,"instanceId",i.get("id"),"withdrawBlockedReason",untouched?"":"已有审批节点办理，请联系审批人退回");
    }
    @Transactional
    public Map<String,Object> withdraw(String type,long document,Map<String,Object> body){
        access(type,document);
        if(!system.hasModuleAccess(AuthContext.userId(),module(type)))throw new ApiException(403,"没有页面访问权限");
        var r=one("SELECT * FROM "+table(type)+" WHERE id=? FOR UPDATE",document);
        if(!"approving".equals(r.get("status")))throw new ApiException(409,"当前单据不在审批中");
        if(!body.containsKey("revision")||id(body.get("revision"))!=id(r.get("revision")))throw new ApiException(409,"单据已变化，请刷新");
        var info=withdrawalInfo(r.get("workflowRequestId"));if(!Boolean.TRUE.equals(info.get("canWithdraw")))throw new ApiException(409,"只能撤回本人发起且尚无节点办理的审批，或由超级管理员撤销");
        var user=system.requireCurrentUser();
        return system.isSuperAdminIdentity(user.userId())?workOrders.getObject().cancelAsAdmin(user,text(info.get("instanceId")),body):workOrders.getObject().withdrawAsSubmitter(user,text(info.get("instanceId")),body);
    }
    private Map<String,Object> object(Object json){try{return mapper.readValue(text(json),Map.class);}catch(Exception e){throw new ApiException(400,"来源资料格式错误");}}
    private void audit(String type,long document,String action,Map<String,Object> detail){
        try{String content=mapper.writeValueAsString(detail);if(type.equals("service-form")||type.equals("payroll"))jdbc.update("INSERT INTO oa_hr_history(entity_type,entity_id,action,detail_json,operator_id) VALUES(?,?,?,?,?)",type.equals("payroll")?"payroll":"serviceForm",document,action,content,AuthContext.userId());else jdbc.update("INSERT INTO oa_finance_history(entity_type,entity_id,action,content,create_by) VALUES(?,?,?,?,?)",type.equals("statement")?"monthlyStatement":"record",document,action,content,AuthContext.username());}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new ApiException(500,"记录操作历史失败");}
    }
}
