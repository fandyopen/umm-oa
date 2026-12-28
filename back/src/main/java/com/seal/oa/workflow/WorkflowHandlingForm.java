package com.seal.oa.workflow;

import com.seal.oa.common.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Form configuration is frozen with each workflow; handling results cannot overwrite application data. */
public final class WorkflowHandlingForm {
    private WorkflowHandlingForm() {}

    public static final String AUTOMATIC_JSON = """
            {"nodes":[{"id":"start","type":"start","name":"发起人"},{"id":"end","type":"end","name":"流程结束"}],
             "edges":[{"source":"start","target":"end"}]}
            """;

    /** Empty designs have no business nodes. Never replace a partial graph or invalid links. */
    public static Map<String,Object> withDefaultNodes(Map<String,Object> process) {
        if (process.isEmpty() || (process.get("nodes") instanceof List<?> nodes && nodes.isEmpty()
                && (!process.containsKey("edges") || process.get("edges") instanceof List<?> edges && edges.isEmpty()))) {
            return Map.of("nodes",List.of(Map.of("id","start","type","start","name","发起人"),
                    Map.of("id","end","type","end","name","流程结束")),
                    "edges",List.of(Map.of("source","start","target","end")));
        }
        return process;
    }

    /** An explicitly connected start/end design means that no human work is required. */
    public static boolean startEndOnly(Map<String,Object> process) {
        if (!(process.get("nodes") instanceof List<?> nodes) || nodes.size() != 2
                || !(nodes.get(0) instanceof Map<?,?> start) || !(nodes.get(1) instanceof Map<?,?> end)
                || !"start".equals(start.get("type")) || !"end".equals(end.get("type"))
                || !(start.get("id") instanceof String startId) || startId.isBlank()
                || !(end.get("id") instanceof String endId) || endId.isBlank() || startId.equals(endId)
                || !(process.get("edges") instanceof List<?> edges) || edges.size() != 1
                || !(edges.get(0) instanceof Map<?,?> edge)) return false;
        return startId.equals(edge.get("source")) && endId.equals(edge.get("target"));
    }

    public static boolean generic(Map<String,Object> node) {
        return "handling".equals(node.get("type")) && "business_form".equals(node.get("businessPage"));
    }

    public static boolean assignsExecutor(Map<String,Object> node) {
        return generic(node) && Boolean.TRUE.equals(node.get("assignExecutor"));
    }

    public static List<Map<String,Object>> fields(Map<String,Object> node) {
        if (!(node.get("handlingFields") instanceof List<?> raw)) return List.of();
        if(raw.size()>30) throw new ApiException(400,"办理表单最多配置30个填写项");
        var result=new ArrayList<Map<String,Object>>();
        var keys=new HashSet<String>();
        for(Object item:raw) {
            if(!(item instanceof Map<?,?> m)) throw new ApiException(400,"办理表单填写项无效");
            var field=new LinkedHashMap<String,Object>();m.forEach((k,v)->field.put(String.valueOf(k),v));
            String key=String.valueOf(field.getOrDefault("key","")),label=String.valueOf(field.getOrDefault("label",""));
            if(!key.matches("[A-Za-z][A-Za-z0-9_]{0,63}") || !keys.add(key) || label.isBlank() || label.length()>100
                    || !Set.of("text","textarea","number","date").contains(String.valueOf(field.get("type"))))
                throw new ApiException(400,"请填写有效且不重复的办理字段标识、名称和控件类型");
            result.add(field);
        }
        return result;
    }

    public static void validateProcess(Map<String,Object> process) {
        if(!(process.get("nodes") instanceof List<?> nodes)) return;
        for(Object item:nodes) {
            if(item instanceof Map<?,?> rawNode && "notify".equals(rawNode.get("type"))){var notification=new LinkedHashMap<String,Object>();rawNode.forEach((k,v)->notification.put(String.valueOf(k),v));BusinessReminderService.validateShape(BusinessReminderService.notificationConfiguration(notification));}
            if(item instanceof Map<?,?> n && n.get("completionNotice") instanceof Map<?,?> rawNotice){var notice=new LinkedHashMap<String,Object>();rawNotice.forEach((k,v)->notice.put(String.valueOf(k),v));BusinessReminderService.validateShape(notice);}
            if(!(item instanceof Map<?,?> raw) || !"handling".equals(raw.get("type"))) continue;
            var node=new LinkedHashMap<String,Object>();raw.forEach((k,v)->node.put(String.valueOf(k),v));
            if(generic(node)) {
                fields(node);
                String source=String.valueOf(node.getOrDefault("assigneeSource","role"));
                if("role".equals(source)) {
                    if(String.valueOf(node.getOrDefault("approver","")).isBlank()) throw new ApiException(400,"请为办理节点选择办理角色");
                } else if(!"field".equals(source) || !Set.of("submitterId","projectOperatorUserId","handlerUserId","managerUserId","ownerUserId").contains(String.valueOf(node.get("assigneeField"))))
                    throw new ApiException(400,"请选择有效的办理人来源和人员字段");
            } else if(!"project_handover".equals(node.get("businessPage")) && node.containsKey("businessPage"))
                throw new ApiException(400,"请选择已接入的业务办理表单");
        }
    }

    public static Map<String,Object> validateData(Map<String,Object> node,Map<String,Object> data) {
        var schema=fields(node);var allowed=new HashSet<String>();schema.forEach(f->allowed.add(String.valueOf(f.get("key"))));
        if(!allowed.containsAll(data.keySet()))throw new ApiException(403,"办理表单包含当前节点未配置的字段");
        var result=new LinkedHashMap<String,Object>();
        for(var field:schema) {
            String key=String.valueOf(field.get("key")),label=String.valueOf(field.get("label"));Object raw=data.get(key);
            String text=raw==null?"":String.valueOf(raw).trim();
            if(text.isEmpty()) {if(Boolean.TRUE.equals(field.get("required")))throw new ApiException(400,"请填写"+label);continue;}
            if(text.length()>4000)throw new ApiException(400,label+"最多4000字");
            if("number".equals(field.get("type"))) {
                try {var value=new BigDecimal(text);if(value.precision()>18 || Math.abs(value.scale())>8)throw new NumberFormatException();result.put(key,value);}
                catch(Exception e){throw new ApiException(400,label+"请输入有效数字");}
            } else if("date".equals(field.get("type"))) {
                try {result.put(key,LocalDate.parse(text).toString());}catch(Exception e){throw new ApiException(400,label+"请输入有效日期");}
            } else result.put(key,text);
        }
        return result;
    }
}
