package com.seal.oa.delivery;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.ContractServiceConfiguration;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.MemberIdentity;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;

/** Versioned handover belongs to a project; employee payroll and customer billing are independent. */
@Service
public class ProjectSpaceService {
    public static final long MODULE=341802;
    private final RecruitmentService db;
    private final DeliveryProjectService projects;
    private final SystemService system;
    private final ContractServiceConfiguration configuration;
    public ProjectSpaceService(RecruitmentService db,DeliveryProjectService projects,SystemService system,ContractServiceConfiguration configuration){this.db=db;this.projects=projects;this.system=system;this.configuration=configuration;}
    private boolean allowed(String action){return system.hasModuleAction(AuthContext.userId(),MODULE,action);}
    private void require(String action){if(!allowed(action))throw new ApiException(403,"没有项目空间操作权限");}
    private Map<String,Object> project(long id,boolean write){
        if(!WorkflowApprovalContext.active(AuthContext.userId()))require("access");
        var p=projects.detail(id);
        if(Boolean.TRUE.equals(p.get("recruitmentRequired")))throw new ApiException(409,"招聘项目继续使用职位与交付流程");
        if(write){
            db.one("SELECT id FROM oa_delivery_project WHERE id=? FOR UPDATE",id);
            p=projects.detail(id);
            if("running".equals(p.get("workflowStatus")))throw new ApiException(409,"项目设置正在审批，请先完成当前操作");
            if(Set.of("completed","cancelled","paused").contains(text(p.get("status"))))throw new ApiException(409,"项目已暂停或结束，仅可查看");
            var contract=db.one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",p.get("contractId"));
            if(num(contract.get("deleted"))!=0||Set.of("completed","terminated","void").contains(text(contract.get("status"))))throw new ApiException(409,"合同已结束，仅可查看项目历史资料");
        }
        return p;
    }
    private boolean manages(Map<String,Object> p){long user=AuthContext.userId();return system.isUnrestricted(user)||num(p.get("managerUserId"))==user;}
    private Map<String,Object> handover(long project,long id,boolean lock){return db.one("SELECT h.* FROM oa_project_handover h WHERE h.id=? AND h.project_id=?"+(lock?" FOR UPDATE":""),id,project);}
    private List<Map<String,Object>> versions(long project){
        var rows=db.rows("SELECT h.*,s.nick_name AS submit_name,u.nick_name AS confirmed_name,w.status AS workflow_status,w.process_instance_id FROM oa_project_handover h LEFT JOIN sys_user s ON s.user_id=h.submit_by LEFT JOIN sys_user u ON u.user_id=h.confirmed_by LEFT JOIN oa_workflow_request w ON w.id=h.workflow_request_id WHERE h.project_id=? ORDER BY h.version_no DESC",project);
        rows.forEach(row->{row.put("data",db.object(row.remove("dataJson")));row.put("canConfirm",allowed("handover_confirm")&&"submitted".equals(row.get("status")));});return rows;
    }
    public Map<String,Object> view(long id){
        var p=project(id,false);var out=new LinkedHashMap<String,Object>();out.put("project",p);out.put("handovers",versions(id));
        var contract=db.one("SELECT c.effective_version,v.snapshot_json FROM oa_crm_contract c JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",p.get("contractId"));
        var signed=configuration.snapshot(num(p.get("contractId")),num(contract.get("effectiveVersion")),db.object(contract.get("snapshotJson")));
        var defaults=new LinkedHashMap<String,Object>();defaults.put("customerName",p.get("customerName"));defaults.put("contractName",p.get("contractName"));defaults.put("serviceType",text(p.get("serviceType")));defaults.put("positions",List.of());
        defaults.put("location","");defaults.put("socialInsurance","");defaults.put("housingFund","");defaults.put("commercialInsurance","");
        defaults.put("contractVersion",contract.get("effectiveVersion"));defaults.put("serviceConfig",signed.getOrDefault("serviceConfig",Map.of()));defaults.put("startDate",signed.getOrDefault("startDate",p.get("projectStartDate")));defaults.put("endDate",signed.getOrDefault("endDate",p.get("projectEndDate")));out.put("defaults",defaults);
        out.put("serviceTypes",db.rows("SELECT dict_value AS `value`,dict_label AS label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND status='0' ORDER BY dict_sort,dict_code"));
        var liveContract=db.one("SELECT status,deleted FROM oa_crm_contract WHERE id=?",p.get("contractId"));
        boolean writable=!Set.of("paused","completed","cancelled").contains(text(p.get("status")))
                && num(liveContract.get("deleted"))==0 && !Set.of("completed","terminated","void").contains(text(liveContract.get("status")))
                && !"running".equals(p.get("workflowStatus"));
        boolean workforceAccess=false;
        try{projects.workforceProject(id);workforceAccess=true;}catch(ApiException ex){if(ex.code()!=403)throw ex;}
        out.put("writable",writable);out.put("readOnlyReason",writable?"":"项目已暂停、结束，或合同／项目操作正在办理，仅可查看已有资料。");
        out.put("canEditProject",allowed("edit")&&!Set.of("completed","cancelled").contains(text(p.get("status")))&&!"running".equals(p.get("workflowStatus")));
        out.put("canEditHandover",writable&&allowed("handover_save"));out.put("canSubmitHandover",writable&&allowed("handover_submit"));out.put("canConfirmHandover",writable&&allowed("handover_confirm")&&manages(p));out.put("canManageMembers",writable&&allowed("space_members")&&manages(p));out.put("canManageFiles",writable&&allowed("space_files"));
        out.put("canViewPeople",workforceAccess&&allowed("workforce"));out.put("canManagePeople",writable&&workforceAccess&&allowed("workforce"));
        out.put("payrollEnabled",Boolean.TRUE.equals(db.object(signed.get("serviceConfig")).get("payrollService")));
        out.put("canViewPayroll",workforceAccess&&allowed("payroll_source"));out.put("canManagePayroll",writable&&workforceAccess&&allowed("payroll_source")&&Boolean.TRUE.equals(out.get("payrollEnabled")));
        out.put("financeVisible",system.hasModuleAction(AuthContext.userId(),341400L,"access"));
        out.put("legacyFormCount",db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_service_form WHERE project_id=?",Integer.class,id));
        out.put("files",db.rows("SELECT f.*,u.nick_name AS operator_name FROM oa_project_space_file f LEFT JOIN sys_user u ON u.user_id=f.create_by WHERE f.project_id=? ORDER BY f.create_time DESC,f.id DESC",id));
        if(allowed("handover_save")||allowed("space_members"))out.put("internalPeople",db.rows("SELECT u.user_id AS id,u.nick_name AS name,d.dept_name FROM sys_user u LEFT JOIN sys_dept d ON d.dept_id=u.dept_id WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u")+" ORDER BY u.nick_name,u.user_id",p.get("tenantId")));
        return out;
    }
    private void event(long project,String type,String content,Map<String,Object> payload){db.jdbc().update("INSERT INTO oa_delivery_project_event(project_id,event_type,content,payload_json,operator_id) VALUES(?,?,?,?,?)",project,type,content,db.json(payload),AuthContext.userId());}
    private Map<String,Object> cleanData(Map<String,Object> input,Map<String,Object> project){
        var result=new LinkedHashMap<String,Object>();
        for(String field:List.of("location","industry","socialInsurance","housingFund","commercialInsurance","settlementNote","invoiceNote","requirements","agreements","risks","remark","changeSummary"))result.put(field,limited(input.get(field),4000,field));
        String type=required(input.getOrDefault("serviceType",project.get("serviceType")),64,"项目服务类型");
        if(!type.equals(text(project.get("serviceType")))&&db.jdbc().queryForObject("SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? AND status='0'",Integer.class,type)!=1)throw new ApiException(400,"请选择启用的项目服务类型");
        result.put("serviceType",type);
        var typeLabels=db.rows("SELECT dict_label FROM sys_dict_data WHERE dict_type='crm_contract_service_type' AND dict_value=? ORDER BY dict_sort,dict_code",type);
        result.put("serviceTypeLabel",typeLabels.isEmpty()?project.getOrDefault("serviceTypeLabel",type):typeLabels.get(0).get("dictLabel"));
        for(String field:List.of("collectionDay","payrollDay")){String value=text(input.get(field));if(!value.isBlank())result.put(field,integer(value,1,31,"每月日期"));}
        for(String field:List.of("collectionMonthOffset","payrollMonthOffset"))result.put(field,integer(input.getOrDefault(field,0),0,1,"月份"));
        var positions=new ArrayList<Map<String,Object>>();
        for(var value:db.array(input.get("positions"))){var row=db.object(value);if(positions.size()>=200)throw new ApiException(400,"岗位最多200行");positions.add(Map.of("name",required(row.get("name"),200,"服务岗位"),"count",integer(row.getOrDefault("count",0),0,100000,"服务人数"),"location",limited(row.get("location"),200,"岗位地点"),"remark",limited(row.get("remark"),1000,"岗位说明")));}
        result.put("positions",positions);
        var contract=db.one("SELECT c.effective_version,v.snapshot_json FROM oa_crm_contract c JOIN oa_crm_contract_version v ON v.contract_id=c.id AND v.version_no=c.effective_version WHERE c.id=?",project.get("contractId"));
        var signed=configuration.snapshot(num(project.get("contractId")),num(contract.get("effectiveVersion")),db.object(contract.get("snapshotJson")));
        result.put("contractId",project.get("contractId"));result.put("contractVersion",contract.get("effectiveVersion"));result.put("customerName",project.get("customerName"));result.put("contractName",project.get("contractName"));
        result.put("startDate",signed.getOrDefault("startDate",project.get("projectStartDate")));result.put("endDate",signed.getOrDefault("endDate",project.get("projectEndDate")));result.put("serviceConfig",signed.getOrDefault("serviceConfig",Map.of()));result.put("serviceFeeRule",signed.getOrDefault("serviceFeeRule",""));
        return result;
    }
    @Transactional public Map<String,Object> saveHandover(long project,Map<String,Object> body){
        require("handover_save");var p=project(project,true);long id=num(body.get("id"));var data=cleanData(db.object(body.get("data")),p);
        if(id>0){var current=handover(project,id,true);db.revision(current,body);if(!Set.of("draft","rejected","withdrawn").contains(text(current.get("status"))))throw new ApiException(409,"已提交或确认的交接表不能直接修改，请撤回或发起项目变更");db.jdbc().update("UPDATE oa_project_handover SET data_json=?,status='draft',revision=revision+1 WHERE id=?",db.json(data),id);}
        else {
            if(db.jdbc().queryForObject("SELECT COUNT(*) FROM oa_project_handover WHERE project_id=? AND status<>'confirmed'",Integer.class,project)>0)throw new ApiException(409,"已有待完成的交接或变更，请先处理当前版本");
            int version=db.jdbc().queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM oa_project_handover WHERE project_id=?",Integer.class,project);
            id=db.insert("INSERT INTO oa_project_handover(project_id,version_no,data_json,create_by) VALUES(?,?,?,?)",project,version,db.json(data),AuthContext.userId());
        }
        event(project,"handover_draft","保存项目交接／变更草稿",Map.of("handoverId",id));return handover(project,id,false);
    }
    public void validate(WorkflowActionContext c){
        long project=num(c.payload().get("projectId"));var p=project(project,true);var h=handover(project,num(c.payload().get("handoverId")),true);
        if(c.requestId()==0){require("handover_submit");db.revision(h,Map.of("revision",c.payload().get("handoverRevision")));if(!Set.of("draft","rejected","withdrawn").contains(text(h.get("status"))))throw new ApiException(409,"该交接版本已提交或确认");if(num(p.get("managerUserId"))==0)throw new ApiException(400,"请先指定项目负责人，再提交交接");
            var data=db.object(h.get("dataJson"));var display=new ArrayList<Map<String,Object>>();
            display.add(Map.of("label","项目","value",p.get("name")));display.add(Map.of("label","交接版本","value","V"+h.get("versionNo")));display.add(Map.of("label","客户及合同","value",p.get("customerName")+" / "+p.get("contractName")));
            var labels=Map.of("location","服务地点","socialInsurance","社保购买说明","housingFund","公积金购买说明","commercialInsurance","商保购买说明","settlementNote","回款／结算约定","agreements","关键约定","changeSummary","本次变更说明","positions","服务岗位及人数");
            labels.forEach((field,label)->{if(data.get(field)!=null&&!text(data.get(field)).isBlank())display.add(Map.of("label",label,"value",data.get(field)));});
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
        db.jdbc().update("UPDATE oa_project_handover SET status='confirmed',confirmed_by=?,confirmed_time=CURRENT_TIMESTAMP,revision=revision+1 WHERE id=?",AuthContext.userId(),id);
        db.jdbc().update("UPDATE oa_delivery_project SET service_type=?,status=CASE WHEN status='unassigned' THEN 'active' ELSE status END,revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=?",data.get("serviceType"),project);
        db.jdbc().update("UPDATE oa_todo SET status='done' WHERE business_type='deliveryProjectFollowup' AND business_id=? AND task_id=?",project,"project-handover-"+id);
        if(handler>0){internal(handler,num(project(project,false).get("tenantId")));todo(handler,project,"项目交接服务事项待办理","project-handover-handler-"+id);}
        event(project,"handover_confirm","项目交接 V"+h.get("versionNo")+" 已确认并锁定",Map.of("handoverId",id,"handlerUserId",handler));
    }
    public void returned(WorkflowActionContext c,boolean withdrawn){db.jdbc().update("UPDATE oa_project_handover SET status=?,revision=revision+1 WHERE id=? AND workflow_request_id=? AND status='approving'",withdrawn?"withdrawn":"rejected",c.payload().get("handoverId"),c.requestId());event(num(c.payload().get("projectId")),"handover_return",withdrawn?"交接审批已撤回":"交接审批已退回",Map.of("handoverId",c.payload().get("handoverId")));}
    @Transactional public void withdraw(long project,long id,Map<String,Object> body){
        var p=project(project,true);var h=handover(project,id,true);db.revision(h,body);if(num(h.get("submitBy"))!=AuthContext.userId()&&!system.isUnrestricted(AuthContext.userId()))throw new ApiException(403,"仅提交人或超级管理员可撤回");if(!"submitted".equals(h.get("status")))throw new ApiException(409,"该交接不能直接撤回，请在审批工单中撤回审批");
        db.jdbc().update("UPDATE oa_project_handover SET status='withdrawn',revision=revision+1 WHERE id=?",id);db.jdbc().update("UPDATE oa_todo SET status='done' WHERE task_id=? AND business_type='deliveryProjectFollowup' AND business_id=?","project-handover-"+id,project);event(project,"handover_return","交接已撤回",Map.of("handoverId",id));
    }
    private void todo(long user,long project,String title,String task){db.jdbc().update("INSERT INTO oa_todo(tenant_id,user_id,title,business_type,business_id,task_id,status) VALUES(?,?,?,'deliveryProjectFollowup',?,?,'todo')",system.requireCurrentUser().tenantId(),user,title,project,task);}
    private void internal(long user,long tenant){db.one("SELECT u.user_id FROM sys_user u WHERE u.user_id=? AND u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),user,tenant);}
    @Transactional public void members(long project,Map<String,Object> body){require("space_members");var p=project(project,true);if(!manages(p))throw new ApiException(403,"仅项目负责人或超级管理员可维护成员");var selected=new LinkedHashSet<Long>();for(Object v:db.array(body.get("userIds"))){long user=num(v);internal(user,num(p.get("tenantId")));selected.add(user);}if(selected.size()>50)throw new ApiException(400,"项目协作成员最多50名");db.jdbc().update("DELETE FROM oa_delivery_project_member WHERE project_id=? AND member_role='collaborator'",project);for(long user:selected)db.jdbc().update("INSERT INTO oa_delivery_project_member(project_id,user_id,member_role) SELECT ?,?,'collaborator' WHERE NOT EXISTS(SELECT 1 FROM oa_delivery_project_member WHERE project_id=? AND user_id=?)",project,user,project,user);event(project,"space_members","更新项目协作成员",Map.of("userIds",selected));}
    @Transactional public void file(long project,Map<String,Object> body){require("space_files");project(project,true);String url=required(body.get("url"),1000,"文件地址");if(!url.startsWith("/profile/")||url.contains("..")||url.contains("\\"))throw new ApiException(400,"请选择通过平台上传的文件");db.insert("INSERT INTO oa_project_space_file(project_id,file_name,file_url,create_by) VALUES(?,?,?,?)",project,required(body.get("name"),255,"文件名称"),url,AuthContext.userId());event(project,"space_file","上传项目文件："+limited(body.get("name"),200,"名称"),Map.of());}
    public List<Map<String,Object>> assignees(String instance,String task){
        var user=system.requireCurrentUser();var rows=db.rows("SELECT t.assignee_id FROM oa_process_instance i JOIN oa_process_task t ON t.instance_id=i.id JOIN oa_workflow_request r ON r.id=i.business_id AND r.tenant_id=i.tenant_id WHERE i.id=? AND t.id=? AND i.tenant_id=? AND i.status='running' AND t.status='todo' AND r.handler_key='delivery.space.handover'",instance,task,user.tenantId());
        if(rows.isEmpty()||(num(rows.get(0).get("assigneeId"))!=user.userId()&&!system.hasModuleAction(user.userId(),341600L,"approve")))throw new ApiException(403,"仅当前审批人可选择办事负责人");
        return db.rows("SELECT u.user_id AS id,u.nick_name AS name FROM sys_user u WHERE u.tenant_id=? AND u.status='0' AND u.del_flag='0' AND "+MemberIdentity.internalCondition("u"),user.tenantId());
    }
    public void approvalFields(WorkflowActionContext c,Map<String,Object> fields){if(!fields.keySet().equals(Set.of("handlerUserId")))throw new ApiException(403,"只允许当前获授权节点指定办事负责人");long id=num(fields.get("handlerUserId"));internal(id,system.requireCurrentUser().tenantId());c.payload().put("handlerUserId",id);}
}
