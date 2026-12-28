package com.seal.oa.workflow;

import com.seal.oa.common.ApiException;
import com.seal.oa.system.ApplicationFlows;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

/** Collect an application. Operational fulfillment (payment, HR changes, stamping) stays separate. */
@Component
public class ApplicationActionHandler implements WorkflowActionHandler {
    private final JdbcTemplate jdbc;

    public ApplicationActionHandler(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public Set<String> handlerKeys() { return Set.of(ApplicationFlows.HANDLER); }
    @Override public boolean supportsAction(long module, String code) {
        return module == ApplicationFlows.MODULE && ApplicationFlows.CODES.contains(code);
    }

    public Map<String,Object> prepare(long user, String code, Map<String,Object> input, String name) {
        var person = jdbc.queryForMap("""
                SELECT u.nick_name,u.user_name,d.dept_name FROM sys_user u
                LEFT JOIN sys_dept d ON d.dept_id=u.dept_id AND d.tenant_id=u.tenant_id AND d.del_flag='0'
                WHERE u.user_id=? AND u.status='0' AND u.del_flag='0'
                """,user);
        var payload = new LinkedHashMap<String,Object>();
        var fields = new ArrayList<Map<String,String>>();
        String reason = field(input,"reason",120);
        if (reason.isEmpty()) throw new ApiException(400,"请填写申请事由");
        String details = field(input,"details",3000);
        payload.put("applicationForm",true);
        payload.put("submitterId",user);
        payload.put("reason",reason);
        payload.put("details",details);
        payload.put("title",name + " · " + reason);
        fields.add(Map.of("label","申请人","value",Objects.toString(person.get("nick_name"),person.get("user_name").toString())));
        fields.add(Map.of("label","所属部门","value",Objects.toString(person.get("dept_name"),"公司直属成员")));
        fields.add(Map.of("label","申请事由","value",reason));
        if (!details.isEmpty()) fields.add(Map.of("label","详细说明","value",details));
        if ("offer_issue".equals(code) && input.get("salaryRequestId") != null) {
            String id = field(input,"salaryRequestId",20);
            var approved = jdbc.queryForList("""
                    SELECT r.title FROM oa_workflow_request r JOIN oa_process_instance i ON i.id=r.process_instance_id
                    WHERE r.id=? AND r.module_id=341901 AND r.action_code='offer_salary'
                    AND r.status='approved' AND i.starter_id=? AND i.tenant_id=r.tenant_id
                    """,String.class,id,user);
            if (approved.isEmpty()) throw new ApiException(400,"请关联本人已通过的 Offer 薪酬申请");
            payload.put("salaryRequestId",id);
            fields.add(Map.of("label","关联薪酬申请","value","#" + id + " " + approved.get(0)));
        }
        var files = new ArrayList<Map<String,String>>();
        if (input.get("files") instanceof List<?> raw) {
            if (raw.size()>5) throw new ApiException(400,"最多上传5个附件");
            for (var item : raw) {
                if (!(item instanceof Map<?,?> file)) throw new ApiException(400,"附件信息无效");
                String path=Objects.toString(file.get("fileName"),"");
                String original=Objects.toString(file.get("name"),"");
                if (!path.matches("(?i)/profile/[0-9]{4}/[0-9]{2}/[0-9]{2}/[a-f0-9]{32}\\.(pdf|png|jpe?g|docx?|xlsx?)")
                        || original.isBlank() || original.length()>255) throw new ApiException(400,"请上传有效的文档或图片附件");
                files.add(Map.of("name",original,"fileName",path));
            }
        }
        payload.put("files",files);
        payload.put("_workflowDisplay",fields);
        return payload;
    }

    private String field(Map<String,Object> input,String key,int limit) {
        String value = Objects.toString(input.get(key),"").trim();
        if (value.length()>limit) throw new ApiException(400,"申请内容超过长度限制");
        return value;
    }

    @Override public void validate(WorkflowActionContext context) {
        if (!supportsAction(context.moduleId(),context.actionCode()) || !Boolean.TRUE.equals(context.payload().get("applicationForm"))
                || !context.payload().containsKey("_workflowDefinition")) throw new ApiException(400,"请先发布并启用申请流程");
    }

    @Override public Object execute(WorkflowActionContext context) {
        return Map.of("applicationId",context.requestId(),"status","approved");
    }
}
