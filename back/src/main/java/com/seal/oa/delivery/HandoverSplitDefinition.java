package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import java.util.*;

public final class HandoverSplitDefinition {
    public static final String PAGE="project_handover", CONFIRM="confirm_project", EXECUTOR="assign_executor";
    private HandoverSplitDefinition() {}
    public static List<Map<String,Object>> nodes(Map<String,Object> definition){
        var result=new ArrayList<Map<String,Object>>();
        if(definition.get("nodes") instanceof List<?> raw)for(Object value:raw){
            if(!(value instanceof Map<?,?> m))throw new ApiException(400,"流程节点无效");
            var n=new LinkedHashMap<String,Object>();m.forEach((k,v)->n.put(String.valueOf(k),v));result.add(n);
        }
        return result;
    }
    public static String action(Map<String,Object> node){return String.valueOf(node.getOrDefault("handlingAction",CONFIRM));}
    public static Set<String> fields(Map<String,Object> node){return switch(action(node)){case CONFIRM->Set.of("projectId","completionNote");case EXECUTOR->Set.of("handlerUserId");default->throw new ApiException(400,"请选择已接入的业务办理事项");};}
    public static Map<String,Object> review(String role,String nodeId){return chain(List.of(Map.of("id","start","type","start","name","发起人"),Map.of("id",nodeId,"type","approval","name","项目经理审批","approver",role,"approvalMode","any"),Map.of("id","end","type","end","name","流程结束")));}
    public static Map<String,Object> assignment(String role){return chain(List.of(
        Map.of("id","start","type","start","name","项目经理确认分配"),
        Map.of("id","project_confirm","type","handling","name","项目负责人确认提交","assigneeSource","field","assigneeField","projectOperatorUserId","businessPage",PAGE,"handlingAction",CONFIRM),
        Map.of("id","backoffice_handle","type","handling","name","中后台指定执行人","assigneeSource","role","approver",role,"businessPage",PAGE,"handlingAction",EXECUTOR,"rejectTo","project_confirm"),
        Map.of("id","result_notice","type","notify","name","通知执行人与销售","recipientFields",List.of("handlerUserId","salesUserId")),Map.of("id","end","type","end","name","办理结束")));}
    private static Map<String,Object> chain(List<Map<String,Object>> nodes){var edges=new ArrayList<Map<String,Object>>();for(int i=0;i<nodes.size()-1;i++)edges.add(Map.of("source",nodes.get(i).get("id"),"target",nodes.get(i+1).get("id")));return Map.of("nodes",nodes,"edges",edges);}
    public static void validate(Map<String,Object> definition,String action){
        if (com.seal.oa.workflow.WorkflowHandlingForm.startEndOnly(definition)) return;
        var nodes=nodes(definition);
        if(nodes.size()<3||nodes.size()>100||!"start".equals(nodes.get(0).get("type"))||!"end".equals(nodes.get(nodes.size()-1).get("type")))throw new ApiException(400,"请配置开始、业务节点和结束节点");
        var ids=new HashMap<String,Integer>();int confirm=-1,executor=-1,approvals=0;boolean notice=false;
        for(int i=0;i<nodes.size();i++){
            var n=nodes.get(i);String id=String.valueOf(n.getOrDefault("id","")),type=String.valueOf(n.get("type"));
            if(!id.matches("[A-Za-z0-9_-]+")||ids.put(id,i)!=null||!Set.of("start","end","approval","handling","notify").contains(type))throw new ApiException(400,"节点类型或标识无效");
            if(i>0&&i<nodes.size()-1&&Set.of("start","end").contains(type))throw new ApiException(400,"开始和结束节点不能放在中间");
            if("approval".equals(type)){approvals++;if(String.valueOf(n.getOrDefault("approver","")).isBlank())throw new ApiException(400,"请选择审批角色");if(n.get("editableFields") instanceof List<?> f&&!f.isEmpty())throw new ApiException(400,"项目负责人通过分配操作指定，执行人通过中后台办理表单指定");}
            if("submit".equals(action)&&"handling".equals(type)&&!com.seal.oa.workflow.WorkflowHandlingForm.generic(n))throw new ApiException(400,"交接审批的办理节点请选择当前业务办理表单");
            if("handling".equals(type)&&!com.seal.oa.workflow.WorkflowHandlingForm.generic(n)){
                if(!PAGE.equals(n.get("businessPage")))throw new ApiException(400,"请选择项目交接表单作为办理页面");fields(n);
                if(CONFIRM.equals(action(n))){if(confirm>=0||executor>=0||!"field".equals(n.get("assigneeSource"))||!"projectOperatorUserId".equals(n.get("assigneeField")))throw new ApiException(400,"负责人确认节点须从交接表的项目负责人字段获取办理人");confirm=i;}
                else{if(confirm<0||executor>=0||!"role".equals(n.get("assigneeSource"))||String.valueOf(n.getOrDefault("approver","")).isBlank())throw new ApiException(400,"请在负责人确认之后，配置按中后台角色办理并指定执行人的节点");executor=i;}
            }
            if("notify".equals(type)){if(n.containsKey("notice")){com.seal.oa.workflow.BusinessReminderService.validateShape(com.seal.oa.workflow.BusinessReminderService.notificationConfiguration(n));}else if(executor<0||!(n.get("recipientFields") instanceof List<?> f)||!f.contains("handlerUserId")||!Set.of("handlerUserId","salesUserId","submitterId","projectOperatorUserId").containsAll(f))throw new ApiException(400,"请在指定执行人之后配置业务提醒，接收人须包含执行人");notice=true;}
        }
        if("submit".equals(action)&&approvals==0&&nodes.stream().noneMatch(com.seal.oa.workflow.WorkflowHandlingForm::generic))throw new ApiException(400,"交接流程须包含审批或办理节点");
        if("assign".equals(action)&&(confirm<0||executor<0||!notice))throw new ApiException(400,"分配办理流程须包含项目负责人确认、中后台指定执行人和结果提醒");
        for(int i=0;i<nodes.size();i++){String target=String.valueOf(nodes.get(i).getOrDefault("rejectTo",""));if(!target.isBlank()&&(!ids.containsKey(target)||ids.get(target)>=i||!Set.of("approval","handling").contains(nodes.get(ids.get(target)).get("type"))))throw new ApiException(400,"退回目标须为前面的审批或办理节点");}
        if(!(definition.get("edges") instanceof List<?> edges))throw new ApiException(400,"请配置流程连线");var links=new HashSet<String>();for(Object e:edges)if(e instanceof Map<?,?> m)links.add(m.get("source")+"->"+m.get("target"));for(int i=0;i<nodes.size()-1;i++)if(!links.remove(nodes.get(i).get("id")+"->"+nodes.get(i+1).get("id")))throw new ApiException(400,"请按顺序连接节点");if(!links.isEmpty())throw new ApiException(400,"存在多余流程连线");
    }
}
