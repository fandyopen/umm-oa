package com.seal.oa.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;
import java.util.function.Predicate;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.oa.MobileController;
import java.util.stream.Collectors;

/** Project ownership follows the creating business operation. A customer, contract or person is never a root. */
final class ProjectDeletionPlan {
    final Map<String,Map<String,Map<String,Object>>> tables = new TreeMap<>();
    final Map<String,Map<String,Object>> sharedItems = new TreeMap<>();
    final Map<String,Map<String,Object>> sharedBatches = new TreeMap<>();
    final Set<String> sharedReceipts = new TreeSet<>();
    final JdbcTemplate jdbc;
    final ObjectMapper json;
    final long tenant;
    final Set<Long> projects = new TreeSet<>();
    final Map<String,Object> root;

    ProjectDeletionPlan(JdbcTemplate jdbc, ObjectMapper json, long tenant, long project) {
        this(jdbc,json,tenant,project,false);
    }

    ProjectDeletionPlan(JdbcTemplate jdbc,ObjectMapper json,long tenant,long id,boolean handover) {
        this.jdbc=jdbc;
        this.json=json;
        this.tenant=tenant;
        if (handover) root=handoverRoot(id);
        else {
            var roots=select("oa_delivery_project","tenant_id=? AND id=?",tenant,id);
            if(roots.size()!=1) throw new ApiException(404,"项目不存在或不属于当前企业");
            root=roots.get(0);
            add("oa_delivery_project",root);
            projects.add(id);
        }
        for(String table: List.of("oa_delivery_project_member","oa_delivery_project_event","oa_delivery_project_job",
                "oa_project_handover_link","oa_project_space_file","oa_project_employee","oa_project_service_form",
                "oa_project_monthly_fulfillment","oa_project_payroll_source","oa_project_recruit_entry","oa_project_cost_estimate",
                "oa_project_event_node","oa_project_commission_selection","oa_crm_contract_monthly_settlement"))
            follow(table,"project_id","oa_delivery_project");
        follow("oa_project_form_employee","form_id","oa_project_service_form");
        if (!projects.isEmpty()) {
            recruitment();
            finance();
            commissionsAndPayroll();
        }
        workflow();
    }

    // A contract may have several independent handovers. Follow only this source and its adopted versions.
    private Map<String,Object> handoverRoot(long id) {
        var selected=select("oa_project_handover","tenant_id=? AND id=?",tenant,id);
        if(selected.size()!=1)throw new ApiException(404,"交接单不存在或不属于当前企业");
        var h=selected.get(0);
        long source=h.get("source_id") instanceof Number n && n.longValue()>0 ? n.longValue() : id;
        take("oa_project_handover","tenant_id=? AND (id=? OR source_id=?)",tenant,source,source);
        Object contract=h.get("contract_id");
        if(!owns("oa_project_handover",source) || !owns("oa_project_handover",id)
                || !values("oa_project_handover","contract_id").equals(Set.of(s(contract))))
            throw new ApiException(409,"交接单版本归属不一致，请先核查");
        var parents=select("oa_crm_contract","tenant_id=? AND id=?",tenant,contract);
        if(parents.size()!=1)throw new ApiException(409,"交接单关联合同不存在");
        var customer=parents.get(0).get("customer_id");
        var ids=values("oa_project_handover","id");
        for(var link:select("oa_project_handover_link","tenant_id=? AND handover_source_id=?",tenant,source)) {
            if(!ids.contains(s(link.get("handover_id"))))throw new ApiException(409,"项目采用的交接版本不一致，请先核查");
            projects.add(((Number)link.get("project_id")).longValue());
        }
        for(var link:matching("oa_project_handover_link","handover_id",ids)) {
            if(!s(tenant).equals(s(link.get("tenant_id"))) || !s(source).equals(s(link.get("handover_source_id"))))
                throw new ApiException(409,"关联项目的交接来源不一致，请先核查");
        }
        for(String legacy:values("oa_project_handover","project_id"))
            if(Long.parseLong(legacy)>0)projects.add(Long.parseLong(legacy));
        for(long project:projects) {
            var projectRows=select("oa_delivery_project","tenant_id=? AND id=? AND contract_id=? AND customer_id=?",tenant,project,contract,customer);
            if(projectRows.size()!=1)throw new ApiException(409,"项目和交接单的客户或合同不一致，请先核查");
            for(var link:select("oa_project_handover_link","project_id=?",project))
                if(!ids.contains(s(link.get("handover_id"))))throw new ApiException(409,"项目同时关联其他交接单，请先核查");
            for(var old:select("oa_project_handover","project_id=?",project))
                if(!ids.contains(s(old.get("id"))))throw new ApiException(409,"项目另有独立交接单，请先核查关联");
            add("oa_delivery_project",projectRows.get(0));
        }
        return Map.of("name",s(h.get("title")),"code","JJ-"+id,"customer_id",customer,"contract_id",contract);
    }

    private boolean projectRef(JsonNode node) {
        return projects.contains(node.path("projectId").asLong());
    }

    private boolean projectLink(JsonNode link) {
        String path=link.path("path").asText();
        return projects.stream().anyMatch(id->("/delivery/projects/"+id+"/space").equals(path))
                || ("/delivery/handovers".equals(path) && refers(link.path("query"),"handoverId","oa_project_handover"));
    }

    static String key(String table,Map<String,Object> row) {
        return BusinessCleanupSql.recordKeys(table).stream().map(k->Objects.requireNonNull(row.get(k)).toString()).collect(Collectors.joining(":"));
    }
    static String s(Object value) {return Objects.toString(value,"");}
    JsonNode tree(Object value) {
        try{return json.readTree(value==null||value.toString().isBlank()?"{}":value.toString());}
        catch(Exception e){throw new ApiException(409,"关联记录中的业务数据格式异常，无法核对归属");}
    }
    List<Map<String,Object>> select(String table,String condition,Object... args) {
        return jdbc.queryForList("SELECT * FROM "+table+" WHERE "+condition,args);
    }
    void add(String table,Map<String,Object> row) {
        if(row.get("tenant_id")!=null && !s(tenant).equals(s(row.get("tenant_id")))) throw new ApiException(409,"关联记录的企业归属不一致");
        tables.computeIfAbsent(table,k->new TreeMap<>()).put(key(table,row),row);
    }
    void take(String table,String condition,Object... args) {
        select(table,condition,args).forEach(row->add(table,row));
    }
    Collection<Map<String,Object>> rows(String table) {return tables.getOrDefault(table,Map.of()).values();}
    Set<String> values(String table,String field) {
        return rows(table).stream().map(row->s(row.get(field))).filter(v->!v.isBlank()).collect(Collectors.toCollection(TreeSet::new));
    }
    boolean owns(String table,Object id) {return tables.getOrDefault(table,Map.of()).containsKey(s(id));}
    List<Map<String,Object>> matching(String table,String field,Collection<String> values) {
        var list=new ArrayList<>(new TreeSet<>(values));
        var result=new ArrayList<Map<String,Object>>();
        for(int start=0;start<list.size();start+=400){
            var part=list.subList(start,Math.min(start+400,list.size()));
            result.addAll(select(table,field+" IN ("+String.join(",",Collections.nCopies(part.size(),"?"))+")",part.toArray()));
        }
        return result;
    }
    void linked(String table,String field,Collection<String> keys) {
        matching(table,field,keys).forEach(row->add(table,row));
    }
    void follow(String table,String field,String parent) {linked(table,field,values(parent,"id"));}
    void typed(String table,String typeField,String idField,String type,String parent) {
        for(var row:matching(table,idField,values(parent,"id")))
            if(type.equals(row.get(typeField)))add(table,row);
    }
    boolean refers(JsonNode node,String field,String table) {return owns(table,node.path(field).asText());}

    private void recruitment() {
        var links=values("oa_delivery_project_job","job_id");
        // Recruiting records the project at JD creation. A subsequently linked existing JD stays independent.
        var created=new HashSet<String>();
        for(var row:select("oa_recruit_event","entity_type='job' AND event_type='project_link'"))
            if(projectRef(tree(row.get("payload_json"))))created.add(s(row.get("entity_id")));
        for(var row:matching("oa_recruit_job","id",created)){
            var current=select("oa_delivery_project_job","job_id=?",row.get("id"));
            if(s(tenant).equals(s(row.get("tenant_id"))) && (current.isEmpty()||links.contains(s(row.get("id")))))add("oa_recruit_job",row);
        }
        for(var row:matching("oa_recruit_job","id",links))
            if("service".equals(row.get("job_kind")))add("oa_recruit_job",row);
        // Project assignment events can also be attached to an independently created JD.
        for(var event:matching("oa_recruit_event","entity_id",links))
            if("job".equals(event.get("entity_type")) && "assign".equals(event.get("event_type"))
                    && projectRef(tree(event.get("payload_json"))))add("oa_recruit_event",event);
        follow("oa_recruit_application","job_id","oa_recruit_job");
        follow("oa_recruit_version","job_id","oa_recruit_job");
        for(String table:List.of("oa_recruit_interview","oa_recruit_attachment","oa_recruit_exception","oa_recruit_guarantee_handling"))
            follow(table,"application_id","oa_recruit_application");
        for(String field:List.of("original_application_id","replacement_application_id"))
            follow("oa_recruit_replacement",field,"oa_recruit_application");
        for(String table:List.of("oa_recruit_event","oa_recruit_approval","oa_hr_handover")){
            boolean handover=table.equals("oa_hr_handover");
            typed(table,handover?"business_type":"entity_type",handover?"business_id":"entity_id","application","oa_recruit_application");
            typed(table,handover?"business_type":"entity_type",handover?"business_id":"entity_id","job","oa_recruit_job");
        }
    }

    private void finance() {
        var terms=values("oa_crm_contract_monthly_settlement","term_key");
        for(String table:List.of("oa_finance_record","oa_crm_contract_receipt","oa_finance_collection","oa_commission_attribution")){
            for(var row:select(table,"contract_id=?",root.get("contract_id"))){
                boolean exact=terms.contains(s(row.get("term_key")));
                if(table.equals("oa_finance_record")){
                    var context=tree(row.get("context_json"));
                    exact |= projectRef(context) || refers(context,"statementId","oa_crm_contract_monthly_settlement");
                }
                if(exact)add(table,row);
            }
        }
        // Costs can be entered against the customer with an explicit project in the frozen context.
        for(var row:select("oa_finance_record","customer_id=? AND contract_id IS NULL AND context_json IS NOT NULL",root.get("customer_id")))
            if(projectRef(tree(row.get("context_json"))))add("oa_finance_record",row);
        follow("oa_finance_record","job_id","oa_recruit_job");
        int count;
        do {
            count=rows("oa_finance_record").size()+rows("oa_crm_contract_receipt").size();
            linked("oa_crm_contract_receipt","id",values("oa_finance_record","receipt_id"));
            for(String field:List.of("receipt_id","original_receipt_id"))follow("oa_finance_record",field,"oa_crm_contract_receipt");
            follow("oa_finance_record","original_record_id","oa_finance_record");
        }while(count!=rows("oa_finance_record").size()+rows("oa_crm_contract_receipt").size());

    }

    private void commissionsAndPayroll() {
        for(long project:projects)take("oa_commission_plan","tenant_id=? AND entity_type='project' AND entity_id=?",tenant,project);
        follow("oa_commission_review","statement_id","oa_crm_contract_monthly_settlement");
        follow("oa_commission_statement_basis","statement_id","oa_crm_contract_monthly_settlement");
        linked("oa_commission_attribution","id",values("oa_commission_statement_basis","attribution_id"));
        follow("oa_commission_attribution","application_id","oa_recruit_application");
        follow("oa_commission_attribution","job_id","oa_recruit_job");
        follow("oa_commission_attribution","parent_id","oa_commission_attribution");
        follow("oa_commission_allocation","attribution_id","oa_commission_attribution");
        // One bank receipt may fund several projects. Preserve its entire transaction and only detach this project's allocations.
        for(var allocation:matching("oa_commission_allocation","receipt_id",values("oa_crm_contract_receipt","id")))
            if(!owns("oa_commission_attribution",allocation.get("attribution_id")))sharedReceipts.add(s(allocation.get("receipt_id")));
        var sharedRecordIds=new TreeSet<String>();
        int previousSize;
        do{
            previousSize=sharedReceipts.size()+sharedRecordIds.size();
            for(var row:rows("oa_finance_record")){
                if(sharedReceipts.contains(s(row.get("receipt_id")))||sharedReceipts.contains(s(row.get("original_receipt_id")))
                        ||sharedRecordIds.contains(s(row.get("original_record_id")))){
                    sharedRecordIds.add(s(row.get("id")));
                    if(row.get("receipt_id")!=null)sharedReceipts.add(s(row.get("receipt_id")));
                }
            }
        }while(previousSize!=sharedReceipts.size()+sharedRecordIds.size());
        if(tables.containsKey("oa_finance_record"))tables.get("oa_finance_record").keySet().removeAll(sharedRecordIds);
        if(tables.containsKey("oa_crm_contract_receipt"))tables.get("oa_crm_contract_receipt").keySet().removeAll(sharedReceipts);
        typed("oa_finance_history","entity_type","entity_id","record","oa_finance_record");
        typed("oa_finance_history","entity_type","entity_id","collection","oa_finance_collection");
        typed("oa_finance_history","entity_type","entity_id","monthlyStatement","oa_crm_contract_monthly_settlement");
        follow("oa_commission_allocation","receipt_id","oa_crm_contract_receipt");
        follow("oa_commission_line","attribution_id","oa_commission_attribution");
        var payrolls=new TreeSet<>(values("oa_project_payroll_source","payroll_id"));
        payrolls.addAll(values("oa_project_service_form","payroll_id"));
        for(var batch:select("oa_hr_payroll","batch_type='project'"))
            if(projectRef(tree(batch.get("rules_json"))))payrolls.add(s(batch.get("id")));
        var attributable=values("oa_commission_attribution","id");
        for(var batch:select("oa_commission_batch","tenant_id=?",tenant)){
            var scope=new HashSet<String>();
            tree(batch.get("scope_json")).forEach(v->scope.add(v.asText()));
            var lines=select("oa_commission_line","batch_id=?",batch.get("id"));
            lines.forEach(r->scope.add(s(r.get("attribution_id"))));
            if(Collections.disjoint(scope,attributable))continue;
            if(attributable.containsAll(scope)){
                add("oa_commission_batch",batch);
                if(batch.get("payroll_id")!=null)payrolls.add(s(batch.get("payroll_id")));
            }else sharedBatches.put(s(batch.get("id")),batch);
        }
        for(var payroll:matching("oa_hr_payroll","id",payrolls)){
            Object id=payroll.get("id");
            boolean otherSource=false;
            for(String table:List.of("oa_project_payroll_source","oa_project_service_form"))
                otherSource |= select(table,"payroll_id=?",id).stream().anyMatch(r->!owns("oa_delivery_project",r.get("project_id")));
            var batches=select("oa_commission_batch","payroll_id=?",id);
            boolean exclusive=batches.stream().allMatch(b->owns("oa_commission_batch",b.get("id")));
            var payrollItems=select("oa_hr_payroll_item","payroll_id=?",id);
            var itemIds=payrollItems.stream().map(item->s(item.get("id"))).toList();
            boolean otherLines=matching("oa_commission_line","payroll_item_id",itemIds).stream()
                    .anyMatch(line->!owns("oa_commission_line",line.get("id")));
            if(!otherSource && !otherLines && exclusive && Set.of("project","commission").contains(s(payroll.get("batch_type"))))
                add("oa_hr_payroll",payroll);
        }
        follow("oa_hr_payroll_item","payroll_id","oa_hr_payroll");
        for(var item:matching("oa_hr_payroll_item","id",values("oa_commission_line","payroll_item_id"))){
            if(owns("oa_hr_payroll_item",item.get("id")))continue;
            var lines=select("oa_commission_line","payroll_item_id=?",item.get("id"));
            var batches=select("oa_hr_payroll","id=?",item.get("payroll_id"));
            if(batches.size()==1 && "commission".equals(batches.get(0).get("batch_type")) &&
                    lines.stream().allMatch(l->owns("oa_commission_line",l.get("id")))) add("oa_hr_payroll_item",item);
            else sharedItems.put(s(item.get("id")),item);
        }
        follow("oa_hr_payment","item_id","oa_hr_payroll_item");
        follow("oa_hr_attachment","payroll_id","oa_hr_payroll");
        follow("oa_commission_adjustment","batch_id","oa_commission_batch");
        for(var entry:Map.of("project","oa_delivery_project","plan","oa_commission_plan","attribution","oa_commission_attribution",
                "allocation","oa_crm_contract_receipt","batch","oa_commission_batch").entrySet())
            typed("oa_commission_history","entity_type","entity_id",entry.getKey(),entry.getValue());
        for(var entry:Map.of("payroll","oa_hr_payroll","payslip","oa_hr_payroll_item","serviceForm","oa_project_service_form",
                "projectEmployee","oa_project_employee","projectPayrollSource","oa_project_payroll_source").entrySet())
            typed("oa_hr_history","entity_type","entity_id",entry.getKey(),entry.getValue());
    }

    private void workflow() {
        var requestIds=new TreeSet<String>();
        for(var table:tables.values())for(var row:table.values())
            row.forEach((k,v)->{if(k.endsWith("_request_id")&&v!=null)requestIds.add(s(v));});
        var handovers=new HashSet<String>();
        for(var row:select("oa_project_handover","tenant_id=?",tenant))
            row.forEach((k,v)->{if(k.endsWith("_request_id")&&v!=null)handovers.add(s(v));});
        for(var row:select("oa_workflow_request","tenant_id=?",tenant)){
            String handler=s(row.get("handler_key"));
            if(handovers.contains(s(row.get("id"))) || handler.startsWith("delivery.handover.") || handler.equals("delivery.space.handover")){
                if(!rows("oa_project_handover").isEmpty() && (requestIds.contains(s(row.get("id"))) ||
                        refers(tree(row.get("payload_json")),"handoverId","oa_project_handover")))add("oa_workflow_request",row);
                continue;
            }
            var input=tree(row.get("payload_json"));
            var result=tree(row.get("result_json"));
            boolean projectAction=Set.of("341802","341305").contains(s(row.get("module_id"))) &&
                    (projectRef(input) || projects.contains(input.path("draftProjectId").asLong()) || projectRef(result));
            if ("delivery.project.add".equals(handler) && refers(input,"handoverId","oa_project_handover") && !projectAction) {
                if ("running".equals(row.get("status")))
                    throw new ApiException(409,"此交接单还有待生效的新建项目申请，请先处理或撤回申请");
                if (!result.hasNonNull("projectId") && !input.hasNonNull("draftProjectId"))projectAction=true;
            }
            boolean downstream=switch(s(row.get("module_id"))){
                case "341400" -> refers(input,"recordId","oa_finance_record")||refers(input,"statementId","oa_crm_contract_monthly_settlement");
                case "341410" -> refers(input,"batchId","oa_commission_batch")||refers(input,"attributionId","oa_commission_attribution");
                case "341005","341409" -> refers(input,"payrollId","oa_hr_payroll");
                case "341301","341303" -> refers(input,"jobId","oa_recruit_job")||refers(input,"applicationId","oa_recruit_application");
                default -> false;
            };
            if(requestIds.contains(s(row.get("id")))||projectAction||downstream) add("oa_workflow_request",row);
        }
        Predicate<JsonNode> projectData=n->projectRef(n) || projects.contains(n.path("draftProjectId").asLong());
        for(var row:select("oa_form_submission","tenant_id=?",tenant))
            if(projectData.test(tree(row.get("data_json"))))add("oa_form_submission",row);
        linked("oa_process_instance","id",values("oa_workflow_request","process_instance_id"));
        typed("oa_process_instance","business_type","business_id","workflowAction","oa_workflow_request");
        typed("oa_process_instance","business_type","business_id","lowcode","oa_form_submission");
        for(String table:List.of("oa_process_task","oa_workflow_cancellation","oa_approval_decision"))
            follow(table,"instance_id","oa_process_instance");
        for(var row:matching("biz_record","business_key",values("oa_process_task","id")))
            if("lowcode:task-comment".equals(row.get("module")))add("biz_record",row);
        follow("oa_todo","process_instance_id","oa_process_instance");
        for(var entry:Map.ofEntries(Map.entry("deliveryProject","oa_delivery_project"),Map.entry("deliveryProjectLaunch","oa_delivery_project"),
                Map.entry("deliveryProjectFollowup","oa_delivery_project"),Map.entry("workflowAction","oa_workflow_request"),
                Map.entry("workflowNotice","oa_workflow_request"),Map.entry("workflowExecution","oa_workflow_request"),
                Map.entry("lowcode","oa_form_submission"),Map.entry("projectPayrollSource","oa_project_payroll_source"),
                Map.entry("hrPayslip","oa_hr_payroll_item"),Map.entry("financeCollection","oa_finance_collection")).entrySet())
            typed("oa_todo","business_type","business_id",entry.getKey(),entry.getValue());
        for(String type:List.of("deliveryProject","deliveryProjectLaunch"))
            typed("oa_business_notice","source_type","source_id",type,"oa_delivery_project");
        for(var row:select("oa_business_notice","tenant_id=? AND source_type='workflowNode'",tenant)){
            var link=tree(row.get("link_json"));
            if((projectLink(link) && owns("oa_workflow_request",row.get("source_id")))
                    || refers(link,"instanceId","oa_process_instance") || refers(link,"requestId","oa_workflow_request"))add("oa_business_notice",row);
        }
        for(var entry: Map.of("projectPayrollSource","oa_project_payroll_source","hrPayslip","oa_hr_payroll_item","financeCollection","oa_finance_collection").entrySet())
            typed("oa_business_notice","source_type","source_id",entry.getKey(),entry.getValue());
        typed("oa_todo","business_type","business_id","configuredBusinessNotice","oa_business_notice");
        mobileReads();
        linked("oa_business_notice_issue","event_token",values("oa_business_notice","event_token"));
        for(var row:jdbc.queryForList("SELECT a.* FROM oa_workflow_action_submission a JOIN sys_user u ON u.user_id=a.user_id WHERE u.tenant_id=?",tenant)){
            var response=tree(row.get("response_json"));
            if(refers(response,"requestId","oa_workflow_request")||refers(response,"instanceId","oa_process_instance")||
                    response.path("moduleId").asLong()==341802 && projectData.test(response.path("result")))
                add("oa_workflow_action_submission",row);
        }
    }
    private void mobileReads(){
        var keys=new TreeSet<String>();
        for(var todo:rows("oa_todo")){
            var row=JdbcMaps.camelCase(todo);
            for(String kind:List.of("todo","done","copy","start"))keys.add(MobileController.key(kind,row));
        }
        for(var task:rows("oa_process_task")){
            var row=Map.<String,Object>of("instanceId",task.get("instance_id"),"taskId",task.get("id"),"createTime",task.get("create_time"));
            for(String kind:List.of("todo","done","start"))keys.add(MobileController.key(kind,row));
        }
        for(var instance:rows("oa_process_instance"))
            keys.add(MobileController.key("start",Map.of("instanceId",instance.get("id"),"taskId","","createTime",instance.get("start_time"))));
        for(var read:matching("oa_mobile_message_read","message_key",keys))
            if(s(tenant).equals(s(read.get("tenant_id"))))add("oa_mobile_message_read",read);
    }

}
