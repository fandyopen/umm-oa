package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcGeneratedKeys;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.lowcode.ModuleFlowBindingService;
import com.seal.oa.system.SystemService;
import com.seal.oa.workflow.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Direct space operations retain their business validation; their configurable flows send information only. */
@Service
public class ProjectSpaceOperationNotifications implements WorkflowActionHandler {
    public static final String HANDLER="delivery.space.operation_notice";
    public static final Set<String> ACTIONS=Set.of("workforce","payroll_source","monthly_manage","space_files","space_members");
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final ModuleFlowBindingService bindings;
    private final SystemService system;private final ObjectProvider<LowCodeWorkflowService> workflows;
    public ProjectSpaceOperationNotifications(JdbcTemplate jdbc,ObjectMapper json,ModuleFlowBindingService bindings,SystemService system,ObjectProvider<LowCodeWorkflowService> workflows){this.jdbc=jdbc;this.json=json;this.bindings=bindings;this.system=system;this.workflows=workflows;}
    @Override public Set<String> handlerKeys(){return Set.of(HANDLER);}
    @Override public boolean supportsAction(long module,String action){return module==341802&&ACTIONS.contains(action);}
    @Override public void validate(WorkflowActionContext context){throw new ApiException(403,"请从项目空间的业务表单提交此操作");}
    @Override public Object execute(WorkflowActionContext context){throw new ApiException(403,"请从项目空间的业务表单提交此操作");}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"提醒流程数据无法保存");}}
    public static void validateDesign(long module,String action,Map<String,Object> process){
        if(module!=341802||!ACTIONS.contains(action))return;
        if(process.get("nodes") instanceof List<?> nodes&&nodes.stream().filter(Map.class::isInstance).map(Map.class::cast).anyMatch(n->Set.of("approval","handling").contains(n.get("type"))))
            throw new ApiException(400,"该空间操作支持仅提醒流程，请使用开始、提醒和结束节点；业务仍在原表单提交");
    }
    public Map<String,Object> before(String action){
        if(!ACTIONS.contains(action))throw new IllegalArgumentException("Unsupported space operation");
        return notificationDesign(action);
    }
    /** Both recruitment onboarding and direct project imports use the user's project-onboarding reminder. */
    public Map<String,Object> beforeStaffAddition(){
        var shared=notificationDesign("recruit_staff");
        return shared.isEmpty()?before("workforce"):shared;
    }
    private Map<String,Object> notificationDesign(String action){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_module_action WHERE module_id=341802 AND action_code=? AND status='0' AND flow_design_enabled=1",Integer.class,action)==0)return Map.of();
        var design=bindings.activeDesign(1,341802,action);if(design.isEmpty())return Map.of();
        try{
            @SuppressWarnings("unchecked") Map<String,Object> process=design.get("process_data") instanceof Map<?,?> m?(Map<String,Object>)m:json.readValue(String.valueOf(design.get("process_data")),LinkedHashMap.class);
            validateDesign(341802,action,process);
            if("recruit_staff".equals(action)&&process.get("nodes") instanceof List<?> nodes&&nodes.stream().filter(Map.class::isInstance).map(Map.class::cast).anyMatch(n->Set.of("approval","handling").contains(n.get("type"))))
                throw new ApiException(400,"直接录入项目员工使用“确认项目增员”的仅提醒流程；当前配置含审批或办理节点，请先调整流程后提交");
            if(!(process.get("nodes") instanceof List<?> nodes)||nodes.stream().filter(Map.class::isInstance).map(Map.class::cast).noneMatch(n->"notify".equals(n.get("type"))))throw new ApiException(400,"请为该空间操作配置提醒节点后发布");
            return Map.of("processData",process,"menuName",String.valueOf(design.get("menu_name")),"configurationActionCode",action);
        }catch(ApiException e){throw e;}catch(Exception e){throw new ApiException(409,"提醒流程配置无效，请重新发布");}
    }
    public void completed(Map<String,Object> frozen,long project,String action,String title,Map<String,Object> result){
        if(frozen.isEmpty())return;
        String configuredAction=String.valueOf(frozen.getOrDefault("configurationActionCode",action));
        String stage=switch(action){case "payroll_source"->"工资资料已提交人事核对，尚未确认发放";case "monthly_manage"->"月度履约资料已保存，尚未确认本月完成";default->"本次项目操作已生效";};
        var actor=system.requireCurrentUser();var payload=Map.of("projectId",project,"submitterId",AuthContext.userId(),"title",title,"_workflowDefinition",frozen,"noticeStage",stage,"originActionCode",action);
        long request=JdbcGeneratedKeys.insert(jdbc,"INSERT INTO oa_workflow_request(tenant_id,module_id,action_code,handler_key,config_json,title,payload_json,result_json,status,create_by,complete_time) VALUES(?,341802,?,?,'{}',?,?,?,'approved',?,CURRENT_TIMESTAMP)","id","操作提醒记录创建失败",actor.tenantId(),configuredAction,HANDLER,title,encode(payload),encode(result),actor.username());
        @SuppressWarnings("unchecked") var process=(Map<String,Object>)frozen.get("processData");
        workflows.getObject().recordCompletedNotifications(341802,configuredAction,request,String.valueOf(frozen.get("menuName")),actor.userId(),actor.nickname(),process);
    }
}
