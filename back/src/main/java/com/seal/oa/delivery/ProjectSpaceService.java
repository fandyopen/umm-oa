package com.seal.oa.delivery;

import com.seal.oa.system.DepartmentMemberOptions;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.ContractServiceConfiguration;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Projects adopt an approved handover version; payroll and customer billing remain project-specific. */
@Service
public class ProjectSpaceService {
    @org.springframework.beans.factory.annotation.Autowired private ProjectLaunchService launch;
    @org.springframework.beans.factory.annotation.Autowired private ProjectSpaceOperationNotifications operationNotices;
    @org.springframework.beans.factory.annotation.Autowired private ProjectEventNodes eventNodes;
    public static final long MODULE=341802;
    public static final long HANDOVER_MODULE=341807;
    @org.springframework.beans.factory.annotation.Autowired private ProjectHandoverLinks handoverLinks;
    private final RecruitmentService db;
    private final DeliveryProjectService projects;
    private final SystemService system;
    private final ContractServiceConfiguration configuration;
    private final ProjectServiceConfiguration projectConfiguration;
    private final DataScopeService scopes;
    private final org.springframework.beans.factory.ObjectProvider<com.seal.oa.lowcode.LowCodeWorkflowService> approvals;
    private final ApprovalDecisionService decisions;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<SplitHandoverService> splitHandovers;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<HandoverWorkflowService> handoverWorkflows;
    public ProjectSpaceService(RecruitmentService db,DeliveryProjectService projects,SystemService system,ContractServiceConfiguration configuration,org.springframework.beans.factory.ObjectProvider<com.seal.oa.lowcode.LowCodeWorkflowService> approvals,ApprovalDecisionService decisions,ProjectServiceConfiguration projectConfiguration,DataScopeService scopes){this.db=db;this.projects=projects;this.system=system;this.configuration=configuration;this.approvals=approvals;this.decisions=decisions;this.projectConfiguration=projectConfiguration;this.scopes=scopes;}
    private boolean allowed(String action){return system.hasModuleAction(AuthContext.userId(),MODULE,action);}
    private void require(String action){if(!allowed(action))throw new ApiException(403,"没有项目空间操作权限");}
    private Map<String,Object> project(long id,boolean write){return project(id,write,0);}
    private Map<String,Object> project(long id,boolean write,long request){

        var p=request>0?projects.handoverWorkflowProject(id,request):projects.spaceProject(id);
        if(write){
            db.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",id);
            p=request>0?projects.handoverWorkflowProject(id,request):projects.spaceProject(id);
            if("running".equals(p.get("workflowStatus")))throw new ApiException(409,"项目设置正在审批，请先完成当前操作");
            if(Set.of("draft","completed","cancelled","paused").contains(text(p.get("status"))))throw new ApiException(409,"项目已暂停或结束，仅可查看");
            var contract=db.one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",p.get("contractId"));
            if(num(contract.get("deleted"))!=0||Set.of("completed","terminated","void").contains(text(contract.get("status"))))throw new ApiException(409,"合同已结束，仅可查看项目历史资料");
        }
        return p;
    }
    private boolean manages(Map<String,Object> p){long user=AuthContext.userId();return system.isUnrestricted(user)||num(p.get("managerUserId"))==user;}
    private Map<String,Object> handover(long project,long id,boolean lock){
        if(!lock){var adopted=handoverLinks.rows(project).stream().filter(h->num(h.get("id"))==id).findFirst();if(adopted.isPresent())return adopted.get();}
        if(lock&&!handoverLinks.link(project).isEmpty()&&num(handoverLinks.link(project).get("handoverId"))==id)throw new ApiException(409,"项目采用的交接版本已锁定，请在项目交接管理中发起新版本审批");
        return db.one("SELECT h.* FROM oa_project_handover h WHERE h.id=? AND h.project_id=?"+(lock?" FOR UPDATE":""),id,project);
    }
    private String handoverStateBlock(Map<String,Object> contract,boolean countApproved){
        if(num(contract.get("deleted"))!=0)return "合同已删除，不能创建交接单";
        if(Set.of("completed","cancelled","void","terminated").contains(text(contract.get("status"))))return "合同已结案、取消、作废或终止，不能创建交接单";
        if(num(contract.get("effectiveVersion"))<=0&&!(countApproved&&"approved".equals(contract.get("status"))))return "签署生效后可创建交接单";
        if("running".equals(contract.get("lifecycleStatus")))return "合同作废或终止正在审批，暂不能创建交接单";
        return "";
    }
    public Map<Long,String> handoverCreationBlocks(Collection<Long> contracts){
        return handoverCreationBlocks(contracts,false);
    }
    private Map<Long,String> handoverCreationBlocks(Collection<Long> contracts,boolean countApproved){
        var result=new LinkedHashMap<Long,String>();if(contracts.isEmpty())return result;
        long actor=AuthContext.userId(),tenant=system.requireCurrentUser().tenantId();
        if(!system.hasModuleAccess(actor,HANDOVER_MODULE)||!system.hasModuleAction(actor,HANDOVER_MODULE,"add")){contracts.forEach(id->result.put(id,"没有项目交接的新建权限"));return result;}
        var scope=scopes.resolve(actor);var related=new HashSet<Long>(db.jdbc().queryForList("SELECT DISTINCT contract_id FROM oa_project_handover WHERE tenant_id=? AND (operator_user_id=? OR manager_approver_id=? OR create_by=?)",Long.class,tenant,actor,actor,actor));
        var args=new ArrayList<Object>();args.add(tenant);args.addAll(contracts);
        for(var c:db.rows("SELECT c.id,c.status,c.deleted,c.effective_version,m.owner_user_id,u.dept_id AS sales_dept_id,w.status AS lifecycle_status FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user u ON u.user_id=m.owner_user_id AND u.tenant_id=c.tenant_id LEFT JOIN oa_workflow_request w ON w.id=c.lifecycle_request_id AND w.tenant_id=c.tenant_id WHERE c.tenant_id=? AND c.id IN ("+String.join(",",Collections.nCopies(contracts.size(),"?"))+")",args.toArray())){
            boolean allowed=scope.all()||num(c.get("ownerUserId"))==actor||!scope.selfOnly()&&scope.deptIds().contains(num(c.get("salesDeptId")))||related.contains(num(c.get("id")));
            result.put(num(c.get("id")),allowed?handoverStateBlock(c,countApproved):"该合同不在你的项目交接数据范围内");
        }
        contracts.forEach(id->result.putIfAbsent(id,"合同不存在或无权访问"));return result;
    }
    private Map<String,Object> contractContext(long contractId){
        long tenant=system.requireCurrentUser().tenantId();var contract=db.one("SELECT c.id,c.tenant_id,c.name,c.code,c.customer_id,c.status,c.deleted,c.effective_version,c.start_date,c.end_date,c.service_type,(SELECT w.status FROM oa_workflow_request w WHERE w.id=c.lifecycle_request_id AND w.tenant_id=c.tenant_id) AS lifecycle_status,v.snapshot_json,m.name AS customer_name,m.owner_user_id,sales.nick_name AS sales_name,sales.dept_id AS sales_dept_id FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user sales ON sales.user_id=m.owner_user_id AND sales.tenant_id=m.tenant_id LEFT JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=? AND c.tenant_id=?",contractId,tenant);
        var scope=scopes.resolve(AuthContext.userId());long user=AuthContext.userId();boolean allowed=scope.all()||num(contract.get("ownerUserId"))==user||(!scope.selfOnly()&&scope.deptIds().contains(num(contract.get("salesDeptId"))))||db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE contract_id=? AND tenant_id=? AND (operator_user_id=? OR manager_approver_id=? OR create_by=?)",Integer.class,contractId,tenant,user,user,user)>0;if(!allowed)throw new ApiException(403,"该合同不在你的项目交接数据范围内");
        String blocked=handoverStateBlock(contract,false);if(!blocked.isBlank())throw new ApiException(409,blocked);
        var signed=configuration.snapshot(contractId,num(contract.get("effectiveVersion")),db.object(contract.get("snapshotJson")));signed=projectConfiguration.snapshot(0,signed);
        var context=new LinkedHashMap<String,Object>();context.put("id",0L);context.put("tenantId",tenant);context.put("contractId",contractId);context.put("contractVersion",contract.get("effectiveVersion"));context.put("contractName",contract.get("name"));context.put("contractCode",contract.get("code"));context.put("customerId",contract.get("customerId"));context.put("customerName",contract.get("customerName"));context.put("salesName",contract.get("salesName"));context.put("managerUserId",0L);context.put("managerName","");context.put("projectStartDate",signed.getOrDefault("startDate",contract.get("startDate")));context.put("projectEndDate",signed.getOrDefault("endDate",contract.get("endDate")));context.put("serviceType",signed.getOrDefault("serviceType",contract.get("serviceType")));context.put("serviceTypeLabel",signed.getOrDefault("serviceTypeLabel",contract.get("serviceType")));
        var company=db.one("SELECT name,industry,address,tax_number FROM oa_merchant WHERE id=? AND tenant_id=?",contract.get("customerId"),tenant);context.put("industry",company.get("industry"));context.put("defaults",signed);return context;
    }
    private boolean hasHandoverAccess(long contractId){try{contractContext(contractId);return true;}catch(ApiException e){if(e.code()==403)return false;throw e;}}
    record PendingHandovers(Set<Long> signed,int awaitingSignature){
        int total(){return signed.size()+awaitingSignature;}
    }
    PendingHandovers pendingHandovers(){
        long actor=AuthContext.userId();
        if(!system.hasModuleAccess(actor,HANDOVER_MODULE)||!system.hasModuleAction(actor,HANDOVER_MODULE,"add"))return new PendingHandovers(Set.of(),0);
        var candidates=db.rows("""
                SELECT c.id,c.effective_version FROM oa_crm_contract c
                WHERE c.tenant_id=? AND c.deleted=0 AND (c.effective_version>0 OR c.status='approved')
                  AND c.status NOT IN ('completed','cancelled','void','terminated')
                  AND NOT EXISTS (SELECT 1 FROM oa_project_handover h
                      WHERE h.tenant_id=c.tenant_id AND h.contract_id=c.id AND h.deleted=0 AND h.status<>'cancelled')
                """,system.requireCurrentUser().tenantId());
        var blocked=handoverCreationBlocks(candidates.stream().map(c->num(c.get("id"))).toList(),true);
        var signed=new HashSet<Long>();
        int awaitingSignature=0;
        for(var c:candidates){
            long id=num(c.get("id"));
            if(!blocked.get(id).isBlank())continue;
            if(num(c.get("effectiveVersion"))>0)signed.add(id);
            else awaitingSignature++;
        }
        return new PendingHandovers(signed,awaitingSignature);
    }
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.oa.CustomerPipelineService> pipeline;
    public Map<String,Object> handoverManagementOptions(){
        if(!system.hasModuleAccess(AuthContext.userId(),HANDOVER_MODULE))throw new ApiException(403,"没有项目交接管理权限");var tenant=system.requireCurrentUser().tenantId();
        var contracts=db.rows("SELECT c.id,c.name,c.code,c.customer_id,c.opportunity_id,m.industry,c.effective_version,c.start_date,c.end_date,c.service_type,m.name AS customer_name,m.owner_user_id,u.dept_id AS sales_dept_id FROM oa_crm_contract c JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user u ON u.user_id=m.owner_user_id AND u.tenant_id=m.tenant_id WHERE c.tenant_id=? AND c.effective_version>0 AND c.deleted=0 AND c.status NOT IN ('completed','cancelled','void','terminated') ORDER BY c.create_time DESC,c.id DESC",tenant).stream().filter(c->{
            try{
                var context=contractContext(num(c.get("id")));
                // 合同分类选填。这里只预填生效版本的分类，保存交接单时再校验必填项。
                var defaults=handoverData(Map.of(),context,text(context.get("serviceType")));
                c.put("defaults",defaults);
                c.put("serviceType",defaults.get("serviceType"));
                c.put("serviceTypeLabel",defaults.get("serviceTypeLabel"));
                return true;
            }catch(ApiException e){if(e.code()==403||e.code()==409)return false;throw e;}
        }).toList();
        pipeline.getObject().prefillHandovers(contracts);
        var pending=pendingHandovers().signed();
        contracts.forEach(c->c.put("pendingHandover",pending.contains(num(c.get("id")))));
        return Map.of("contracts",contracts,"serviceTypes",serviceTypes(),"handoverFields",List.of("positions","socialInsurance","housingFund","commercialInsurance","settlementNote","invoiceFields","requirements","agreements","risks"));
    }
    private List<Map<String,Object>> serviceTypes(){
        return db.rows("SELECT dict_value AS `value`,dict_label AS label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND status='0' ORDER BY dict_sort,dict_code");
    }
    public List<Map<String,Object>> handoverManagementList(){return handoverManagementList(Map.of());}
    public List<Map<String,Object>> handoverManagementList(Map<String,String> query){
        if(!system.hasModuleAccess(AuthContext.userId(),HANDOVER_MODULE))throw new ApiException(403,"没有项目交接管理权限");long tenant=system.requireCurrentUser().tenantId();
        var types=new HashMap<String,String>();
        db.rows("SELECT dict_value,dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' ORDER BY dict_sort,dict_code").forEach(t->types.putIfAbsent(text(t.get("dictValue")),text(t.get("dictLabel"))));
        var out=new ArrayList<Map<String,Object>>();
        boolean canDeleteHandoverTree=system.isSuperAdminIdentity(AuthContext.userId());
        for(var h:db.rows("SELECT h.*,c.name AS contract_name,c.code AS contract_code,m.name AS customer_name,m.owner_user_id,owner.dept_id AS sales_dept_id,s.nick_name AS submit_name,creator.nick_name AS create_by_name,op.nick_name AS operator_name,handler.nick_name AS handler_name FROM oa_project_handover h JOIN oa_crm_contract c ON c.id=h.contract_id AND c.tenant_id=h.tenant_id JOIN oa_merchant m ON m.id=c.customer_id AND m.tenant_id=c.tenant_id LEFT JOIN sys_user owner ON owner.user_id=m.owner_user_id AND owner.tenant_id=h.tenant_id LEFT JOIN sys_user s ON s.user_id=h.submit_by AND s.tenant_id=h.tenant_id LEFT JOIN sys_user creator ON creator.user_id=h.create_by AND creator.tenant_id=h.tenant_id LEFT JOIN sys_user op ON op.user_id=h.operator_user_id AND op.tenant_id=h.tenant_id LEFT JOIN sys_user handler ON handler.user_id=h.handler_user_id AND handler.tenant_id=h.tenant_id WHERE h.tenant_id=? AND h.deleted=0 ORDER BY h.create_time DESC,h.id DESC",tenant)){
            if(!handoverWorkflows.getObject().related(h))continue;
            h.put("data",db.object(h.remove("dataJson")));handoverLinks.decorate(h);
            String normalized=ProjectStatus.handover(text(h.get("status")));h.put("displayStatus",normalized);
            if(!text(query.get("status")).isBlank()&&!"all".equals(query.get("status"))&&!normalized.equals(query.get("status")))continue;
            var requests=db.rows("SELECT w.status,t.task_kind FROM oa_workflow_request w LEFT JOIN oa_process_task t ON t.id=w.process_task_id AND t.instance_id=w.process_instance_id WHERE w.id=? AND w.tenant_id=?",h.get("workflowRequestId"),tenant);
            boolean running=!requests.isEmpty()&&"running".equals(requests.get(0).get("status"));
            h.put("flowProgress",running?("handling".equals(requests.get(0).get("taskKind"))?"待办理":"待审批"):"");
            boolean own=num(h.get("createBy"))==AuthContext.userId()||system.isSuperAdminIdentity(AuthContext.userId());
            h.put("canDeleteHandoverTree",canDeleteHandoverTree);
            h.put("canDelete",own&&Set.of("draft","cancelled").contains(text(h.get("status")))&&!running&&system.hasModuleAction(AuthContext.userId(),HANDOVER_MODULE,"remove"));
            h.put("canCancel",own&&Set.of("draft","rejected","withdrawn").contains(text(h.get("status")))&&!running&&system.hasModuleAction(AuthContext.userId(),HANDOVER_MODULE,"cancel"));
            h.put("linkedProjects",handoverLinks.visibleProjects(h,true));
            boolean added=false;
            for(var p:db.array(h.get("linkedProjects")).stream().map(db::object).filter(p->num(p.get("handoverId"))==num(h.get("id"))).toList()){
                String selected=query.getOrDefault("projectStatus","active");
                if(!"all".equals(selected)&&!selected.equals(ProjectStatus.lifecycle(p)))continue;
                var row=new LinkedHashMap<String,Object>(h);long project=num(p.get("id"));var adopted=handoverLinks.link(project);
                if(!adopted.isEmpty()){
                    var snapshot=db.object(adopted.get("snapshotJson"));row.put("data",db.object(snapshot.get("dataJson")));
                    row.put("title",snapshot.getOrDefault("title",h.get("title")));row.put("sourceVersionNo",adopted.get("versionNo"));
                }
                row.put("rowKey",h.get("id")+":"+project);row.put("projectId",project);row.put("projectName",p.get("name"));row.put("projectCode",p.get("code"));row.put("projectStatus",ProjectStatus.lifecycle(p));
                row.put("operatorName",text(p.get("managerName")));row.put("handlerName",text(p.get("handlerName")));
                row.put("projectServiceType",text(p.get("serviceType")));row.put("projectServiceTypeLabel",types.getOrDefault(text(p.get("serviceType")),text(p.get("serviceType"))));
                row.put("executionProgress",p.getOrDefault("executionProgress",Map.of()));row.put("linkedProjects",List.of(p));out.add(row);added=true;
            }
            boolean associated=db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover_link WHERE handover_id=? AND tenant_id=?",Integer.class,h.get("id"),tenant)>0||num(h.get("projectId"))>0;
            if(!added&&!associated){h.put("rowKey","handover:"+h.get("id"));h.put("projectId",null);h.put("linkedProjects",List.of());out.add(h);}
        }
        return out.stream().filter(r->num(query.get("contractId"))==0||num(query.get("contractId"))==num(r.get("contractId")))
                .filter(r->num(query.get("projectId"))==0||num(query.get("projectId"))==num(r.get("projectId")))
                .filter(r->text(query.get("executionStatus")).isBlank()||text(query.get("executionStatus")).equals(db.object(r.get("executionProgress")).get("status")))
                .filter(r->{String keyword=text(query.get("keyword")).toLowerCase(Locale.ROOT);return List.of("title","projectName","projectCode","customerName","contractName").stream().anyMatch(k->text(r.get(k)).toLowerCase(Locale.ROOT).contains(keyword));}).toList();
    }
    public Map<String,Object> standaloneHandoverFields(long contractId,Map<String,Object> body){
        var context=contractContext(contractId);return Map.of("title",required(body.get("title"),200,"交接主题／项目范围"),"data",cleanData(db.object(body.get("data")),context));
    }
    @Transactional public Map<String,Object> saveStandaloneHandover(long contractId,Map<String,Object> body){
        long id=num(body.get("id"));String action=id==0?"add":"edit";if(!system.hasModuleAction(AuthContext.userId(),HANDOVER_MODULE,action))throw new ApiException(403,"没有项目交接新建／修改权限");var fields=standaloneHandoverFields(contractId,body);if(id>0){var old=db.one("SELECT * FROM oa_project_handover WHERE id=? AND contract_id=? AND tenant_id=? AND deleted=0 FOR UPDATE",id,contractId,system.requireCurrentUser().tenantId());db.revision(old,body);if(!Set.of("draft","rejected","withdrawn").contains(text(old.get("status"))))throw new ApiException(409,"已提交的交接单不能直接修改，请按流程退回或发起新版本");}
        String title=text(fields.get("title"));var data=db.object(fields.get("data"));long rowId=id;
        if(id==0)rowId=db.insert("INSERT INTO oa_project_handover(tenant_id,project_id,contract_id,title,version_no,data_json,create_by) VALUES(?,NULL,?,?,0,?,?)",system.requireCurrentUser().tenantId(),contractId,title,db.json(data),AuthContext.userId());
        else db.jdbc().update("UPDATE oa_project_handover SET title=?,data_json=?,status='draft',revision=revision+1 WHERE id=?",title,db.json(data),id);
        long savedId=rowId;return handoverManagementList().stream().filter(r->num(r.get("id"))==savedId).findFirst().orElseThrow(()->new ApiException(409,"交接单保存成功，请刷新查看"));
    }
    @Transactional public Map<String,Object> submitStandaloneHandover(long id,Map<String,Object> body){
        return handoverWorkflows.getObject().submit(id,body);
    }
    public List<Map<String,Object>> availableHandovers(long contractId){
        if(!system.hasModuleAction(AuthContext.userId(),DeliveryProjectService.LEDGER,"add"))throw new ApiException(403,"没有建立项目权限");
        contractContext(contractId);long tenant=system.requireCurrentUser().tenantId();
        var latest=new LinkedHashMap<Long,Map<String,Object>>();
        for(var h:db.rows("SELECT h.*,COALESCE(s.nick_name,creator.nick_name) AS submit_name FROM oa_project_handover h LEFT JOIN sys_user s ON s.user_id=h.submit_by AND s.tenant_id=h.tenant_id LEFT JOIN sys_user creator ON creator.user_id=h.create_by AND creator.tenant_id=h.tenant_id WHERE h.tenant_id=? AND h.contract_id=? AND h.deleted=0 AND h.status IN ('approved','confirmed') ORDER BY h.source_version_no DESC,h.create_time DESC,h.id DESC",tenant,contractId))latest.putIfAbsent(handoverLinks.root(h),h);
        return latest.values().stream().peek(h->{h.put("data",db.object(h.remove("dataJson")));handoverLinks.decorate(h);}).toList();
    }

    public Map<String,Object> validateProjectHandover(long handoverId,long contractId,long tenant,long currentRequest){
        return handoverLinks.approved(handoverId,contractId,tenant);
    }
    @Transactional public void associateSubmittedHandover(long projectId,long handoverId,long contractId,long managerId){
        handoverLinks.attach(projectId,handoverId,contractId,managerId);
        db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,'handover_link','关联已审批的项目交接单',?,?)",projectId,db.json(Map.of("handoverId",handoverId,"contractId",contractId)),AuthContext.userId());
    }
    private List<Map<String,Object>> versions(long project,Map<String,Object> p){
        var rows=handoverLinks.rows(project);
        for(var row:rows){
            var users=db.rows("SELECT user_id,nick_name FROM sys_user WHERE tenant_id=? AND user_id IN (?,?)",p.get("tenantId"),row.get("submitBy"),row.get("confirmedBy"));
            users.forEach(u->{if(num(u.get("userId"))==num(row.get("submitBy")))row.put("submitName",u.get("nickName"));if(num(u.get("userId"))==num(row.get("confirmedBy")))row.put("confirmedName",u.get("nickName"));});
            var workflow=db.rows("SELECT status,process_instance_id FROM oa_workflow_request WHERE id=? AND tenant_id=?",row.get("workflowRequestId"),p.get("tenantId"));
            if(!workflow.isEmpty()){row.put("workflowStatus",workflow.get(0).get("status"));row.put("processInstanceId",workflow.get(0).get("processInstanceId"));}
        }
        rows.forEach(row->{
            var data=db.object(row.remove("dataJson"));row.put("data",data);
            row.put("canConfirm",allowed("handover_confirm")&&"submitted".equals(row.get("status")));
            row.put("projectManagerName",p.getOrDefault("managerName",""));
            var tasks=db.rows("SELECT t.id AS task_id,t.task_name,t.assignee_id,t.assignee_name,t.status,t.complete_time,t.create_time FROM oa_process_task t JOIN oa_process_instance i ON i.id=t.instance_id WHERE i.id=? AND i.business_id=? AND i.tenant_id=? ORDER BY t.create_time,t.id",row.get("processInstanceId"),row.get("workflowRequestId"),p.get("tenantId"));
            var request=db.rows("SELECT payload_json FROM oa_workflow_request WHERE id=? AND tenant_id=? AND handler_key IN ('delivery.space.handover','delivery.handover.submit','delivery.handover.assign','delivery.handover.review')",row.get("workflowRequestId"),p.get("tenantId"));
            var payload=request.isEmpty()?Map.<String,Object>of():db.object(request.get(0).get("payloadJson"));
            if(Boolean.TRUE.equals(payload.get("standaloneHandover"))&&!"review".equals(payload.get("handoverPhase"))){
                var reviewNodes=db.array(db.object(db.object(payload.get("_workflowDefinition")).get("processData")).get("nodes")).stream().map(db::object)
                        .filter(n->("approval".equals(n.get("type"))&&db.array(n.get("editableFields")).contains("handlerUserId"))||HandoverSplitDefinition.EXECUTOR.equals(n.get("handlingAction"))).map(n->"::"+text(n.get("id"))+"::").toList();
                tasks=tasks.stream().filter(t->reviewNodes.stream().anyMatch(node->text(t.get("taskId")).contains(node))).toList();
            }
            tasks.forEach(task->task.put("audit",decisions.find(text(task.get("taskId")))));row.put("backofficeApprovals",tasks);
            long handler=num(payload.get("handlerUserId"));
            if(handler==0){var assigned=db.rows("SELECT user_id FROM oa_todo WHERE tenant_id=? AND business_type='deliveryProjectFollowup' AND business_id=? AND task_id=? ORDER BY id DESC LIMIT 1",p.get("tenantId"),project,"project-handover-handler-"+row.get("id"));if(!assigned.isEmpty())handler=num(assigned.get(0).get("userId"));}
            var executor=handler>0?db.rows("SELECT nick_name FROM sys_user WHERE user_id=? AND tenant_id=?",handler,p.get("tenantId")):List.<Map<String,Object>>of();
            row.put("executorUserId",handler);row.put("executorName",executor.isEmpty()?"":executor.get(0).get("nickName"));
            if(Boolean.TRUE.equals(row.get("adopted"))&&(num(row.get("projectId"))!=project||num(p.get("handlerUserId"))>0)){row.put("executorUserId",p.get("handlerUserId"));row.put("executorName",p.getOrDefault("handlerName",""));}
        });return rows;
    }
    public Map<String,Object> view(long id){
        var p=project(id,false);var out=new LinkedHashMap<String,Object>();out.put("project",p);
        projects.requireSpaceView(p,"view_space");
        boolean handoverVisible=projects.canSpaceView(p,"view_handover");
        out.put("canViewHandover",handoverVisible);out.put("handovers",handoverVisible?versions(id,p):List.of());
        for(var entry:Map.of("canViewJobs","view_jobs","canViewMonthly","view_monthly","canViewFiles","view_files","canViewMembers","view_members").entrySet())
            out.put(entry.getKey(),projects.canSpaceView(p,entry.getValue()));
        out.put("launch",launch.permissions(p));
        out.put("canEstimate",system.hasModuleAccess(AuthContext.userId(),ProjectEstimateService.MODULE));
        if(Boolean.TRUE.equals(out.get("canViewMembers")))out.put("internalMembers",internalMembers(p));
        var contract=db.one("SELECT c.effective_version,v.snapshot_json FROM oa_crm_contract c JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",p.get("contractId"));
        var signed=configuration.snapshot(num(p.get("contractId")),num(contract.get("effectiveVersion")),db.object(contract.get("snapshotJson")));
        signed=projectConfiguration.snapshot(id,signed);
        var defaults=new LinkedHashMap<String,Object>();defaults.put("customerName",p.get("customerName"));defaults.put("contractName",p.get("contractName"));defaults.put("serviceType",text(p.get("serviceType")));defaults.put("positions",List.of());
        var customer=db.one("SELECT name,industry,address,tax_number FROM oa_merchant WHERE id=? AND tenant_id=?",p.get("customerId"),p.get("tenantId"));
        defaults.put("partyAName",customer.get("name"));defaults.put("industry",text(customer.get("industry")));
        defaults.put("partyBName",text(signed.get("partyBName")));defaults.put("handoverPersonName",text(p.get("salesName")));
        defaults.put("invoiceTitle",customer.get("name"));defaults.put("invoiceTaxNumber",text(customer.get("taxNumber")));defaults.put("invoiceAddress",text(customer.get("address")));
        var accounts=db.rows("SELECT bank,account FROM oa_merchant_account WHERE merchant_id=? ORDER BY id",p.get("customerId"));
        if(accounts.size()==1){defaults.put("invoiceBankName",text(accounts.get(0).get("bank")));defaults.put("invoiceBankAccount",text(accounts.get(0).get("account")));}
        var serviceConfig=db.object(signed.get("serviceConfig"));defaults.put("invoiceType",text(serviceConfig.get("invoiceType")));defaults.put("taxMethod",text(serviceConfig.get("taxMethod")));
        defaults.put("collectionTiming","by");defaults.put("payrollTiming","on");defaults.put("collectionMonthOffset",0);defaults.put("payrollMonthOffset",0);
        for(String field:List.of("location","socialInsurance","housingFund","commercialInsurance","commercialInsuranceType","commercialInsuranceCost","initialHeadcountNote","businessNature","invoiceCategory"))defaults.put(field,"");
        defaults.put("contractVersion",contract.get("effectiveVersion"));defaults.put("serviceConfig",signed.getOrDefault("serviceConfig",Map.of()));defaults.put("projectServiceVersion",signed.getOrDefault("projectServiceVersion",0));defaults.put("startDate",signed.getOrDefault("startDate",p.get("projectStartDate")));defaults.put("endDate",signed.getOrDefault("endDate",p.get("projectEndDate")));out.put("defaults",defaults);
        out.put("serviceTypes",serviceTypes());
        var liveContract=db.one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",p.get("contractId"));
        boolean writable=!Set.of("draft","paused","completed","cancelled").contains(text(p.get("status")))
                && num(liveContract.get("deleted"))==0 && !Set.of("completed","terminated","void").contains(text(liveContract.get("status")))
                && !"running".equals(p.get("workflowStatus"));
        boolean workforceAccess=false;
        try{projects.workforceProject(id);workforceAccess=true;}catch(ApiException ex){if(ex.code()!=403)throw ex;}
        out.put("writable",writable);out.put("readOnlyReason",writable?"":"项目已暂停、结束，或合同／项目操作正在办理，仅可查看已有资料。");
        out.put("canEditProject",allowed("access")&&allowed("edit")&&!Set.of("draft","completed","cancelled").contains(text(p.get("status")))&&!"running".equals(p.get("workflowStatus")));
        out.put("canEditHandover",false);out.put("canSubmitHandover",false);out.put("canConfirmHandover",false);out.put("canManageMembers",writable&&projects.canSpaceOperate(p,"space_members"));out.put("canManageFiles",writable&&projects.canSpaceOperate(p,"space_files"));
        out.put("canViewPeople",projects.canSpaceView(p,"view_workforce"));out.put("canManagePeople",writable&&workforceAccess&&projects.canSpaceOperate(p,"workforce"));
        out.put("payrollEnabled",Boolean.TRUE.equals(db.object(signed.get("serviceConfig")).get("payrollService")));
        out.put("canViewPayroll",projects.canSpaceView(p,"view_payroll")&&(!Boolean.TRUE.equals(p.get("recruitmentRequired"))||"company".equals(db.object(p.get("serviceConfig")).get("employmentEmployer"))));out.put("canManagePayroll",writable&&workforceAccess&&projects.canSpaceOperate(p,"payroll_source")&&Boolean.TRUE.equals(out.get("payrollEnabled")));
        out.put("canManageRecruitment",writable&&projects.canSpaceOperate(p,"jobs"));out.put("canViewPipeline",projects.canSpaceView(p,"view_pipeline"));out.put("canUseRecruitmentModule",system.hasModuleAccess(AuthContext.userId(),341303L));out.put("canOnboard",writable&&workforceAccess&&projects.canSpaceOperate(p,"recruit_staff")&&projects.canSpaceOperate(p,"workforce"));out.put("personalView",!allowed("access"));
        out.put("financeVisible",system.hasModuleAction(AuthContext.userId(),341400L,"access"));
        out.put("legacyFormCount",db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Integer.class,id));
        if(Boolean.TRUE.equals(out.get("canViewFiles")))out.put("files",db.rows("SELECT f.*,u.nick_name AS operator_name FROM oa_project_space_file f LEFT JOIN sys_user u ON u.user_id=f.create_by WHERE f.project_id=? ORDER BY f.create_time DESC,f.id DESC",id));
        boolean viewEvents = projects.canSpaceView(p, "view_events");
        out.put("canViewEvents", viewEvents);
        out.put("canManageEvents", viewEvents && writable && projects.canSpaceOperate(p, "space_events"));
        if (viewEvents) out.put("eventNodes", eventNodes.list(id));
        if(Boolean.TRUE.equals(out.get("canManageMembers")))out.put("internalPeople",DepartmentMemberOptions.paths(db.jdbc(),num(p.get("tenantId")),db.rows("SELECT u.user_id AS id,u.nick_name AS name,u.dept_id,d.dept_name FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u")+" ORDER BY u.nick_name,u.user_id",p.get("tenantId"))));
        if(!Boolean.TRUE.equals(out.get("canViewJobs")))p.remove("jobs");
        if(!Boolean.TRUE.equals(out.get("canViewMembers")))p.remove("members");
        out.put("canViewLegacyForms",workforceAccess&&(allowed("workforce")||allowed("service_followup")||allowed("service_void")));
        if(!handoverVisible)out.remove("defaults");
        out.put("readOnlyAccess",!Boolean.TRUE.equals(out.get("canManageEvents"))&&!Boolean.TRUE.equals(out.get("canEditProject"))&&!Boolean.TRUE.equals(out.get("canManagePeople"))&&!Boolean.TRUE.equals(out.get("canManagePayroll"))&&!Boolean.TRUE.equals(out.get("canManageRecruitment"))&&!Boolean.TRUE.equals(out.get("canManageFiles"))&&!Boolean.TRUE.equals(out.get("canManageMembers"))&&!projects.canSpaceOperate(p,"monthly_manage")&&!projects.canSpaceOperate(p,"month_complete")&&!Boolean.TRUE.equals(db.object(out.get("launch")).get("canSubmit")));
        p.put("canAccept",Boolean.TRUE.equals(p.get("canAccept"))&&projects.canSpaceOperate(p,"accept"));
        return out;
    }
    private void requireEventWrite(long projectId) {
        require("space_events");
        var project = project(projectId, true);
        projects.requireSpaceOperation(project, "space_events");
    }

    @Transactional
    public Map<String,Object> saveEvent(long projectId, Long nodeId, Map<String,Object> body) {
        requireEventWrite(projectId);
        long saved = eventNodes.save(projectId, nodeId, body);
        event(projectId, "event_node", nodeId == null ? "新增项目事件节点" : "修改项目事件节点", Map.of("nodeId", saved));
        return Map.of("id", saved);
    }

    @Transactional
    public void deleteEvent(long projectId, long nodeId, long revision) {
        requireEventWrite(projectId);
        eventNodes.delete(projectId, nodeId, revision);
        event(projectId, "event_node", "删除项目事件节点", Map.of("nodeId", nodeId));
    }

    public Map<String,Object> approval(long project,long record){
        var p=project(project,false);var h=handover(project,record,false);
        projects.requireSpaceView(p,"view_handover");
        var tasks=db.rows("SELECT t.id,t.assignee_id,t.status,i.status AS instance_status FROM oa_workflow_request w JOIN oa_process_instance i ON i.id=w.process_instance_id AND i.business_id=w.id AND i.tenant_id=w.tenant_id JOIN oa_process_task t ON t.instance_id=i.id WHERE w.id=? AND w.tenant_id=? AND w.handler_key IN ('delivery.space.handover','delivery.handover.review','delivery.handover.submit','delivery.handover.assign') ORDER BY CASE WHEN t.status='todo' AND i.status='running' THEN 0 ELSE 1 END,t.create_time DESC,t.id DESC",h.get("workflowRequestId"),p.get("tenantId"));
        if(tasks.isEmpty())throw new ApiException(409,"该交接版本没有可查看的审批流程，请刷新后重试");
        var task=tasks.get(0);
        if(num(task.get("assigneeId"))==AuthContext.userId()&&"todo".equals(task.get("status"))&&"running".equals(task.get("instanceStatus")))return approvals.getObject().pendingTask(text(task.get("id")),AuthContext.userId());
        var detail=approvals.getObject().approvalDetail(text(task.get("id")),num(p.get("tenantId")));
        detail.put("canApprove",false);detail.put("approvalEditableFields",List.of());return detail;
    }

    /** Display roster derived from business links; does not add membership or grant permissions. */
    private List<Map<String,Object>> internalMembers(Map<String,Object> p){
        long project=num(p.get("id"));
        var roles=new LinkedHashMap<Long,LinkedHashSet<String>>();
        addMemberRole(roles,p.get("salesUserId"),"销售负责人");
        addMemberRole(roles,p.get("managerUserId"),"项目负责人");
        addMemberRole(roles,p.get("handlerUserId"),"办事负责人");
        for(Object value:db.array(p.get("members"))){
            var member=db.object(value);
            addMemberRole(roles,member.get("userId"),"owner".equals(member.get("memberRole"))?"交付负责人":"内部协作");
        }
        for(Object value:db.array(p.get("jobs"))){
            var job=db.object(value);
            if("deleted".equals(job.get("status")))continue;
            addMemberRole(roles,job.get("ownerUserId"),"service".equals(job.get("jobKind"))?"服务 JD 负责人":"职位负责人");
            for(Object user:db.array(job.get("collaboratorsJson")))addMemberRole(roles,user,"职位协作");
            addMemberRole(roles,job.get("handlerUserId"),"办事负责人");
        }
        // Include the effective handover and any pending change. Draft/rejected/withdrawn history is not current staffing.
        var approvalMembers=db.rows("""
                SELECT h.submit_by,h.manager_approver_id,h.operator_user_id,h.handler_user_id,
                       w.handler_key,w.payload_json,t.id AS task_id,t.task_kind,t.assignee_id,a.operator_id
                FROM oa_project_handover h
                JOIN oa_delivery_project p ON p.id=h.project_id
                LEFT JOIN oa_workflow_request w ON w.id=h.workflow_request_id AND w.tenant_id=p.tenant_id AND w.handler_key IN ('delivery.space.handover','delivery.handover.submit','delivery.handover.assign','delivery.handover.review')
                LEFT JOIN oa_process_instance i ON i.id=w.process_instance_id AND i.business_id=w.id AND i.tenant_id=w.tenant_id
                LEFT JOIN oa_process_task t ON t.instance_id=i.id
                LEFT JOIN oa_approval_decision a ON a.task_id=t.id AND a.tenant_id=p.tenant_id
                WHERE h.project_id=? AND p.tenant_id=? AND (h.status IN ('approving','handling','backoffice') OR (h.status='confirmed' AND h.version_no=(SELECT MAX(v.version_no) FROM oa_project_handover v WHERE v.project_id=h.project_id AND v.status='confirmed')))
                ORDER BY h.version_no,t.create_time,t.id
                """,project,p.get("tenantId"));
        for(var approval:approvalMembers){
            addMemberRole(roles,approval.get("submitBy"),"交接提交人");
            addMemberRole(roles,approval.get("managerApproverId"),"项目经理审批人");
            addMemberRole(roles,approval.get("operatorUserId"),"项目承办人员");
            addMemberRole(roles,approval.get("handlerUserId"),"办事负责人");
            boolean backofficeNode="delivery.handover.assign".equals(approval.get("handlerKey"))&&HandoverSplitDefinition.nodes(db.object(db.object(db.object(approval.get("payloadJson")).get("_workflowDefinition")).get("processData"))).stream().anyMatch(n->HandoverSplitDefinition.EXECUTOR.equals(n.get("handlingAction"))&&text(approval.get("taskId")).contains("::"+n.get("id")+"::"));
            String role=backofficeNode?"中后台办理人":"handling".equals(approval.get("taskKind"))?"项目承办人员":"delivery.handover.submit".equals(approval.get("handlerKey"))?"交接审批人":"中后台审批人";
            addMemberRole(roles,approval.get("assigneeId"),role);
            addMemberRole(roles,approval.get("operatorId"),role);
        }
        // Only the latest confirmed handover defines current responsibility, not draft approvals or old todos.
        var confirmed=db.rows("SELECT id FROM oa_project_handover WHERE project_id=? AND status='confirmed' ORDER BY version_no DESC LIMIT 1",project);
        if(!confirmed.isEmpty())for(var todo:db.rows("SELECT DISTINCT user_id FROM oa_todo WHERE tenant_id=? AND business_type='deliveryProjectFollowup' AND business_id=? AND task_id=?",p.get("tenantId"),project,"project-handover-handler-"+confirmed.get(0).get("id")))
            addMemberRole(roles,todo.get("userId"),"办事负责人");
        for(var form:db.rows("SELECT DISTINCT handler_user_id FROM oa_project_service_form WHERE project_id=? AND status IN ('active','completed')",project))
            addMemberRole(roles,form.get("handlerUserId"),"服务表单办事负责人");
        if(roles.isEmpty())return List.of();
        var parameters=new ArrayList<Object>();parameters.add(p.get("tenantId"));parameters.addAll(roles.keySet());
        // Explicitly linked administrator accounts are participants too; still exclude outsourced users and other tenants.
        var users=db.rows("SELECT u.user_id,u.nick_name AS user_name,d.dept_name,u.status AS account_status,e.employment_status FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id LEFT JOIN oa_hr_employee e ON e.user_id=u.user_id WHERE u.tenant_id=? AND u.del_flag='0' AND NOT EXISTS(SELECT 1 FROM sys_dept external_dept WHERE external_dept.dept_id=u.dept_id AND external_dept.tenant_id=u.tenant_id AND external_dept.dept_type='outsourced') AND u.user_id IN ("+String.join(",",Collections.nCopies(roles.size(),"?"))+")",parameters.toArray());
        var byUser=new HashMap<Long,Map<String,Object>>();users.forEach(u->byUser.put(num(u.get("userId")),u));
        var result=new ArrayList<Map<String,Object>>();
        roles.forEach((user,labels)->{if(byUser.containsKey(user)){var row=byUser.get(user);row.put("roles",new ArrayList<>(labels));result.add(row);}});
        return result;
    }
    private void addMemberRole(Map<Long,LinkedHashSet<String>> roles,Object value,String label){long user=num(value);if(user>0)roles.computeIfAbsent(user,key->new LinkedHashSet<>()).add(label);}
    private void event(long project,String type,String content,Map<String,Object> payload){db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,?,?,?,?)",project,type,content,db.json(payload),AuthContext.userId());}
    private Map<String,Object> cleanData(Map<String,Object> input,Map<String,Object> project){
        String type=required(input.getOrDefault("serviceType",project.get("serviceType")),64,"合作类型");
        return handoverData(input,project,type);
    }
    private Map<String,Object> handoverData(Map<String,Object> input,Map<String,Object> project,String type){
        var result=new LinkedHashMap<String,Object>();
        for(String field:List.of("location","industry","socialInsurance","housingFund","commercialInsurance","remark","changeSummary"))result.put(field,limited(input.get(field),4000,field));
        for(String field:List.of("settlementNote","invoiceNote","requirements","agreements","risks"))result.put(field,limited(input.get(field),12000,field));
        var textFields=Map.ofEntries(Map.entry("partyBName",500),Map.entry("businessNature",500),Map.entry("commercialInsuranceType",500),Map.entry("commercialInsuranceCost",500),Map.entry("initialHeadcountNote",1000),Map.entry("handoverPersonName",200),Map.entry("invoiceCategory",1000),Map.entry("invoiceTitle",200),Map.entry("invoiceTaxNumber",128),Map.entry("invoiceAddress",500),Map.entry("invoicePhone",64),Map.entry("invoiceBankName",200),Map.entry("invoiceBankAccount",128),Map.entry("invoiceBankBranch",200),Map.entry("invoiceBankRoutingNumber",64));
        textFields.forEach((field,max)->result.put(field,limited(input.get(field),max,field)));
        result.put("partyAName",limited(input.getOrDefault("partyAName",project.get("customerName")),200,"甲方公司"));
        if(text(result.get("handoverPersonName")).isBlank())result.put("handoverPersonName",text(project.get("salesName")));
        var inputConfig=db.object(input.get("serviceConfig")); // Legacy drafts store invoice choices inside serviceConfig.
        for(String field:List.of("invoiceType","taxMethod")){
            String value=text(input.getOrDefault(field,inputConfig.get(field)));
            if(!value.isBlank()&&!("invoiceType".equals(field)?Set.of("special","ordinary"):Set.of("general","difference","exempt")).contains(value))throw new ApiException(400,"请选择有效的开票类型和计税方式");
            result.put(field,value);
        }
        for(String field:List.of("collectionTiming","payrollTiming")){
            String value=text(input.getOrDefault(field,"on"));if(!Set.of("on","by").contains(value))throw new ApiException(400,"收款及发薪日期方式无效");result.put(field,value);
        }
        if(!type.equals(text(project.get("serviceType")))&&db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? AND status='0'",Integer.class,type)!=1)throw new ApiException(400,"请选择启用的合作类型");
        result.put("serviceType",type);
        if(type.isBlank())result.put("serviceTypeLabel","");
        else {
            var typeLabels=db.rows("SELECT dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? ORDER BY dict_sort,dict_code",type);
            result.put("serviceTypeLabel",typeLabels.isEmpty()?project.getOrDefault("serviceTypeLabel",type):typeLabels.get(0).get("dictLabel"));
        }
        for(String field:List.of("collectionDay","payrollDay")){String value=text(input.get(field));if(!value.isBlank())result.put(field,integer(value,1,31,"每月日期"));}
        for(String field:List.of("collectionMonthOffset","payrollMonthOffset"))result.put(field,integer(input.getOrDefault(field,0),0,1,"月份"));
        var positions=new ArrayList<Map<String,Object>>();
        for(var value:db.array(input.get("positions"))){var row=db.object(value);if(positions.size()>=200)throw new ApiException(400,"岗位最多200行");positions.add(Map.of("name",required(row.get("name"),200,"服务岗位"),"count",integer(row.getOrDefault("count",0),0,100000,"服务人数"),"location",limited(row.get("location"),200,"岗位地点"),"remark",limited(row.get("remark"),1000,"岗位说明")));}
        result.put("positions",positions);
        if(input.containsKey("salesContact")) result.put("salesContact",limited(input.get("salesContact"),4000,"客户对接人"));
        if(input.containsKey("customerFiles")) result.put("customerFiles",com.seal.oa.oa.OpportunityProfile.files(input.get("customerFiles")));
        var contract=db.one("SELECT c.effective_version,v.snapshot_json FROM oa_crm_contract c JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",project.get("contractId"));
        var signed=configuration.snapshot(num(project.get("contractId")),num(contract.get("effectiveVersion")),db.object(contract.get("snapshotJson")));
        signed=projectConfiguration.snapshot(num(project.get("id")),signed);
        result.put("projectManagerUserId",project.get("managerUserId"));result.put("projectManagerName",project.getOrDefault("managerName",""));
        result.put("contractId",project.get("contractId"));result.put("contractVersion",contract.get("effectiveVersion"));result.put("customerName",project.get("customerName"));result.put("contractName",project.get("contractName"));
        result.put("startDate",signed.getOrDefault("startDate",project.get("projectStartDate")));result.put("endDate",signed.getOrDefault("endDate",project.get("projectEndDate")));result.put("serviceConfig",signed.getOrDefault("serviceConfig",Map.of()));result.put("projectServiceVersion",signed.getOrDefault("projectServiceVersion",0));result.put("serviceFeeRule",signed.getOrDefault("serviceFeeRule",""));
        return result;
    }
    @Transactional public Map<String,Object> saveHandover(long project,Map<String,Object> body){
        require("handover_save");var p=project(project,true);long id=num(body.get("id"));var data=cleanData(db.object(body.get("data")),p);
        if(id>0){var current=handover(project,id,true);db.revision(current,body);if(!Set.of("draft","rejected","withdrawn").contains(text(current.get("status"))))throw new ApiException(409,"已提交或确认的交接表不能直接修改，请撤回或发起项目变更");db.jdbc().update("UPDATE oa_project_handover SET data_json=?,status='draft',revision=revision+1 WHERE id=?",db.json(data),id);}
        else {
            if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=? AND status<>'confirmed'",Integer.class,project)>0)throw new ApiException(409,"已有待完成的交接或变更，请先处理当前版本");
            int version=db.jdbc().queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM oa_project_handover WHERE project_id=?",Integer.class,project);
            id=db.insert("INSERT INTO oa_project_handover(tenant_id,project_id,contract_id,version_no,data_json,create_by) VALUES(?,?,?, ?,?,?)",p.get("tenantId"),project,p.get("contractId"),version,db.json(data),AuthContext.userId());
        }
        var adopted=handoverLinks.link(project);long root=adopted.isEmpty()?db.jdbc().queryForObject("SELECT MIN(COALESCE(source_id,id)) FROM oa_project_handover WHERE project_id=?",Long.class,project):num(adopted.get("handoverSourceId"));
        db.jdbc().update("UPDATE oa_project_handover SET source_id=?,source_version_no=CASE WHEN version_no>0 THEN version_no ELSE 1 END WHERE id=? AND source_id IS NULL",root,id);
        event(project,"handover_draft","保存项目交接／变更草稿",Map.of("handoverId",id));return handover(project,id,false);
    }
    private String schedule(Map<String,Object> data,String key){
        if(num(data.get(key+"Day"))==0)return "未约定";
        return (num(data.get(key+"MonthOffset"))>0?"次月":"每月")+" "+data.get(key+"Day")+" 日"+("by".equals(data.get(key+"Timing"))?"前":"");
    }
    public void validate(WorkflowActionContext c){
        long project=num(c.payload().get("projectId"));var p=project(project,true,c.requestId());var h=handover(project,num(c.payload().get("handoverId")),true);
        if(c.requestId()==0){require("handover_submit");db.revision(h,Map.of("revision",c.payload().get("handoverRevision")));if(!Set.of("draft","rejected","withdrawn").contains(text(h.get("status"))))throw new ApiException(409,"该交接版本已提交或确认");if(num(p.get("managerUserId"))==0)throw new ApiException(400,"请先指定项目负责人，再提交交接");
            var data=db.object(h.get("dataJson"));var display=new ArrayList<Map<String,Object>>();
            display.add(Map.of("label","项目","value",p.get("name")));display.add(Map.of("label","交接版本","value","V"+h.get("versionNo")));display.add(Map.of("label","客户及合同","value",p.get("customerName")+" / "+p.get("contractName")));
            var labels=new LinkedHashMap<String,String>();
            String[][] fields={{"partyAName","甲方公司"},{"partyBName","乙方主体"},{"serviceTypeLabel","合作类型"},{"businessNature","实际业务性质"},{"startDate","合同开始日期"},{"endDate","合同结束日期"},{"positions","岗位及初始人数"},{"initialHeadcountNote","初始人数及增员说明"},{"industry","甲方行业"},{"location","项目人员所在地"},{"handoverPersonName","交接人"},{"socialInsurance","社保情况"},{"housingFund","公积金补充说明"},{"commercialInsuranceType","商保类型"},{"commercialInsuranceCost","商保费用"},{"commercialInsurance","商保补充说明"},{"settlementNote","回款周期／结算规则"},{"invoiceType","发票类型编码"},{"taxMethod","计税方式编码"},{"invoiceCategory","发票类目"},{"invoiceTitle","开票公司名称"},{"invoiceTaxNumber","税号"},{"invoiceAddress","开票地址"},{"invoicePhone","开票电话"},{"invoiceBankName","开户银行"},{"invoiceBankAccount","银行账号"},{"invoiceBankBranch","开户网点"},{"invoiceBankRoutingNumber","开户行行号"},{"invoiceNote","开票补充要求"},{"requirements","项目需求摘要"},{"agreements","项目关键约定"},{"risks","合同风险要点"},{"remark","备注"},{"changeSummary","本次变更说明"}};
            for(String[] field:fields)labels.put(field[0],field[1]);
            display.add(Map.of("label","项目收款日期","value",schedule(data,"collection")));display.add(Map.of("label","发薪日期","value",schedule(data,"payroll")));
            labels.forEach((field,label)->{if(data.get(field)!=null&&!text(data.get(field)).isBlank()){
                Object value=data.get(field);
                if("positions".equals(field))value=db.array(value).stream().map(db::object).map(row->text(row.get("name"))+"："+row.get("count")+"人"+(text(row.get("location")).isBlank()?"":"，"+row.get("location"))+(text(row.get("remark")).isBlank()?"":"，"+row.get("remark"))).collect(java.util.stream.Collectors.joining("\n"));
                if("invoiceType".equals(field)){label="发票类型";value=Map.of("special","增值税专用发票","ordinary","增值税普通发票").getOrDefault(text(value),text(value));}
                if("taxMethod".equals(field)){label="计税方式";value=Map.of("general","一般计税","difference","差额计税","exempt","免税／其他").getOrDefault(text(value),text(value));}
                display.add(Map.of("label",label,"value",value));
            }});
            c.payload().put("projectHandover",true);c.payload().put("submitterId",AuthContext.userId());c.payload().put("_workflowDisplay",display);c.payload().remove("handlerUserId");
        }else if(!"approving".equals(h.get("status"))||num(h.get("workflowRequestId"))!=c.requestId())throw new ApiException(409,"交接审批版本已变化");
    }
    public void submitted(WorkflowActionContext c){validate(new WorkflowActionContext(0,c.moduleId(),c.actionCode(),c.handlerKey(),c.config(),c.payload(),c.operatorId(),c.operatorName()));db.jdbc().update("UPDATE oa_project_handover SET status='approving',workflow_request_id=?,submit_by=?,submit_time=CURRENT_TIMESTAMP WHERE id=?",c.requestId(),num(c.payload().get("submitterId")),c.payload().get("handoverId"));}
    public Object execute(WorkflowActionContext c){
        validate(c);long id=num(c.payload().get("handoverId")),project=num(c.payload().get("projectId"));
        if(c.requestId()==0){db.jdbc().update("UPDATE oa_project_handover SET status='submitted',submit_by=?,submit_time=CURRENT_TIMESTAMP,workflow_request_id=NULL,revision=revision+1 WHERE id=?",AuthContext.userId(),id);var p=project(project,false);todo(num(p.get("managerUserId")),project,"项目交接待确认："+p.get("name"),"project-handover-"+id);event(project,"handover_submit","项目交接已提交，等待项目负责人确认",Map.of("handoverId",id));}
        else confirm(project,id,num(c.payload().get("handlerUserId")),true);
        return Map.of("projectId",project,"handoverId",id);
    }
    @Transactional public void confirm(long project,long id,Map<String,Object> body){
        require("handover_confirm");var p=project(project,true);if(!manages(p))throw new ApiException(403,"仅项目负责人或超级管理员可以确认接收");var h=handover(project,id,true);db.revision(h,body);if(!"submitted".equals(h.get("status")))throw new ApiException(409,"交接不在待确认状态");
        if(num(h.get("submitBy"))==AuthContext.userId()&&!system.isUnrestricted(AuthContext.userId()))throw new ApiException(403,"交出人与接收确认人应为不同人员");
        confirm(project,id,0,false);
    }
    private void confirm(long project,long id,long handler,boolean workflow){
        var h=handover(project,id,true);if(!(workflow?"approving":"submitted").equals(h.get("status")))throw new ApiException(409,"交接已处理");var data=db.object(h.get("dataJson"));
        db.jdbc().update("UPDATE oa_project_handover SET status='confirmed',confirmed_by=?,confirmed_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=?",AuthContext.userId(),id);handoverLinks.freezeLegacy(project,id);
        db.jdbc().update("UPDATE oa_delivery_project SET service_type=?,status=CASE WHEN status='unassigned' AND ?=0 THEN 'active' ELSE status END,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",data.get("serviceType"),Boolean.TRUE.equals(db.object(data.get("serviceConfig")).get("recruitmentRequired"))?1:0,project);
        db.jdbc().update("UPDATE oa_todo SET status='done' WHERE business_type='deliveryProjectFollowup' AND business_id=? AND task_id=?",project,"project-handover-"+id);
        if(handler>0){internal(handler,num(db.one("SELECT tenant_id FROM oa_delivery_project WHERE id=?",project).get("tenantId")));todo(handler,project,"项目交接服务事项待办理","project-handover-handler-"+id);}
        event(project,"handover_confirm","项目交接 V"+h.get("versionNo")+" 已确认并锁定",Map.of("handoverId",id,"handlerUserId",handler));
    }
    public void returned(WorkflowActionContext c,boolean withdrawn){db.jdbc().update("UPDATE oa_project_handover SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=? AND status='approving'",withdrawn?"withdrawn":"rejected",c.payload().get("handoverId"),c.requestId());event(num(c.payload().get("projectId")),"handover_return",withdrawn?"交接审批已撤回":"交接审批已退回",Map.of("handoverId",c.payload().get("handoverId")));}
    @Transactional public void withdraw(long project,long id,Map<String,Object> body){
        var p=project(project,true);var h=handover(project,id,true);db.revision(h,body);if(num(h.get("submitBy"))!=AuthContext.userId()&&!system.isUnrestricted(AuthContext.userId()))throw new ApiException(403,"仅提交人或超级管理员可撤回");if(!"submitted".equals(h.get("status")))throw new ApiException(409,"该交接不能直接撤回，请在审批工单中撤回审批");
        db.jdbc().update("UPDATE oa_project_handover SET status='withdrawn',revision=revision+1 WHERE id=?",id);db.jdbc().update("UPDATE oa_todo SET status='done' WHERE task_id=? AND business_type='deliveryProjectFollowup' AND business_id=?","project-handover-"+id,project);event(project,"handover_return","交接已撤回",Map.of("handoverId",id));
    }
    private void todo(long user,long project,String title,String task){db.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(?,?,?,'deliveryProjectFollowup',?,?,'todo')",system.requireCurrentUser().tenantId(),user,title,project,task);}
    private void internal(long user,long tenant){db.one("SELECT u.user_id FROM sys_user u WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),user,tenant);}
    @Transactional public void members(long project,Map<String,Object> body){require("space_members");var p=project(project,true);if(!manages(p))throw new ApiException(403,"仅项目负责人或超级管理员可维护成员");var notice=operationNotices.before("space_members");var selected=new LinkedHashSet<Long>();for(Object v:db.array(body.get("userIds"))){long user=num(v);internal(user,num(p.get("tenantId")));selected.add(user);}if(selected.size()>50)throw new ApiException(400,"项目协作成员最多50名");db.jdbc().update("DELETE FROM oa_delivery_project_member WHERE project_id=? AND member_role='collaborator'",project);for(long user:selected)db.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) SELECT ?,?,'collaborator' WHERE NOT EXISTS(SELECT 1 FROM oa_delivery_project_member WHERE project_id=? AND user_id=?)",project,user,project,user);event(project,"space_members","更新项目协作成员",Map.of("userIds",selected));operationNotices.completed(notice,project,"space_members","项目协作成员已更新："+p.get("name"),Map.of("projectId",project));}
    @Transactional public void file(long project,Map<String,Object> body){require("space_files");var p=project(project,true);projects.requireSpaceOperation(p,"space_files");var notice=operationNotices.before("space_files");String url=required(body.get("url"),1000,"文件地址");if(!url.startsWith("/profile/")||url.contains("..")||url.contains("\\"))throw new ApiException(400,"请选择通过平台上传的文件");db.insert("INSERT INTO oa_project_space_file(project_id,file_name,file_url,create_by) VALUES(?,?,?,?)",project,required(body.get("name"),255,"文件名称"),url,AuthContext.userId());event(project,"space_file","上传项目文件："+limited(body.get("name"),200,"名称"),Map.of());operationNotices.completed(notice,project,"space_files","项目文件已更新："+p.get("name"),Map.of("projectId",project));}
    public List<Map<String,Object>> assignees(String instance,String task){
        var user=system.requireCurrentUser();var rows=db.rows("SELECT t.assignee_id FROM oa_process_instance i JOIN oa_process_task t ON t.instance_id=i.id JOIN oa_workflow_request r ON r.id=i.business_id AND r.tenant_id=i.tenant_id WHERE i.id=? AND t.id=? AND i.tenant_id=? AND i.status='running' AND t.status='todo' AND r.handler_key='delivery.space.handover'",instance,task,user.tenantId());
        if(rows.isEmpty()||(num(rows.get(0).get("assigneeId"))!=user.userId()&&!system.hasModuleAction(user.userId(),341600L,"approve")))throw new ApiException(403,"仅当前审批人可选择办事负责人");
        return DepartmentMemberOptions.paths(db.jdbc(),user.tenantId(),db.rows("SELECT u.user_id AS id,u.nick_name AS name,u.dept_id FROM sys_user u WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),user.tenantId()));
    }
    public void approvalFields(WorkflowActionContext c,Map<String,Object> fields){if(!fields.keySet().equals(Set.of("handlerUserId")))throw new ApiException(403,"只允许当前获授权节点指定办事负责人");long id=num(fields.get("handlerUserId"));internal(id,system.requireCurrentUser().tenantId());c.payload().put("handlerUserId",id);}
}
