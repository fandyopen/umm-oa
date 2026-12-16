package com.seal.oa.workflow;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.recruitment.RecruitmentPipelineService;
import com.seal.oa.recruitment.RecruitmentService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.seal.oa.recruitment.RecruitmentService.*;

@Component
public class RecruitmentGuaranteeWaiverHandler implements WorkflowActionHandler {
    private final JdbcTemplate jdbc;
    private final RecruitmentService recruitment;
    private final RecruitmentPipelineService pipeline;

    public RecruitmentGuaranteeWaiverHandler(JdbcTemplate jdbc, RecruitmentService recruitment,
                                               RecruitmentPipelineService pipeline) {
        this.jdbc = jdbc;
        this.recruitment = recruitment;
        this.pipeline = pipeline;
    }

    @Override public Set<String> handlerKeys() { return Set.of("recruit.guarantee.waiver"); }

    @Override public boolean supportsAction(long moduleId, String actionCode) {
        return moduleId == RecruitmentService.PIPELINE && "waiver".equals(actionCode);
    }

    @Override public void validateConfiguration(long moduleId, String actionCode, Map<String, Object> config) {
        if (!supportsAction(moduleId, actionCode)) throw new ApiException(400, "客户提前验收审批动作配置无效");
    }

    @Override public void validate(WorkflowActionContext context) {
        if (!supportsAction(context.moduleId(), context.actionCode())
                || !"recruit.guarantee.waiver".equals(context.handlerKey()))
            throw new ApiException(400, "客户提前验收审批执行器与按钮不匹配");
        if (context.requestId() == 0 && !context.payload().containsKey("_workflowDefinition"))
            throw new ApiException(409, "请先为“申请客户提前验收”配置并启用审批流程");
        if (context.requestId() > 0) pending(context.requestId());
        validateRequest(context.payload(), context.requestId() == 0, context.requestId() > 0);
    }

    private Map<String, Object> validateRequest(Map<String, Object> payload, boolean submission, boolean workflowExecution) {
        long id = num(payload.get("entityId"));
        Map<String, Object> application = workflowExecution ? pipeline.workflowApplication(id) : pipeline.application(id, true);
        if (submission) {
            payload.keySet().retainAll(Set.of("entityId", "revision", "eventDate", "reason", "attachmentId", "title", "_workflowDefinition"));
            recruitment.revision(application, payload);
            payload.put("reason", required(payload.get("reason"), 2000, "客户提前验收原因"));
            payload.put("submitterId", AuthContext.userId());
            payload.put("customerName", application.get("customerName"));
            payload.put("talentName", application.get("talentName"));
            payload.put("jobTitle", application.get("jobTitle"));
            payload.put("guaranteeEnd", application.get("guaranteeEnd"));
        }
        if (!"guarantee".equals(text(application.get("stage"))) || !"active".equals(text(application.get("guaranteeStatus"))))
            throw new ApiException(409, "只有保证期中的候选人才可申请提前验收");
        if (num(application.get("revision")) != num(payload.get("revision")))
            throw new ApiException(409, "候选人流程已更新，请刷新后重新申请");
        LocalDate eventDate = date(payload.get("eventDate"), "客户验收日期");
        LocalDate entryDate = date(application.get("actualEntryDate"), "实际入职日期");
        LocalDate guaranteeEnd = date(application.get("guaranteeEnd"), "保证期结束日期");
        if (eventDate.isBefore(entryDate) || eventDate.isAfter(today()) || !eventDate.isBefore(guaranteeEnd))
            throw new ApiException(400, "客户验收日期须在实际入职日至保证期结束日前，且不能晚于今天");
        long attachmentId = num(payload.get("attachmentId"));
        List<Map<String, Object>> files = attachmentId <= 0 ? List.of() : recruitment.rows("SELECT original_name,content_type FROM oa_recruit_attachment WHERE id=? AND application_id=?", attachmentId, id);
        if (files.isEmpty())
            throw new ApiException(400, "请选择当前候选人流程中的客户验收确认凭据");
        if (submission) {
            payload.put("attachmentName", files.get(0).get("originalName"));
            payload.put("attachmentContentType", files.get(0).get("contentType"));
            payload.put("_workflowDisplay", java.util.List.of(
                    Map.of("label", "客户名称", "value", text(application.get("customerName"))),
                    Map.of("label", "招聘职位", "value", text(application.get("jobTitle"))),
                    Map.of("label", "候选人", "value", text(application.get("talentName"))),
                    Map.of("label", "客户验收日期", "value", eventDate.toString()),
                    Map.of("label", "原保证期结束日", "value", guaranteeEnd.toString()),
                    Map.of("label", "客户确认凭据", "value", text(files.get(0).get("originalName"))),
                    Map.of("label", "申请原因", "value", text(payload.get("reason")))));
        }
        if (submission && jdbc.queryForObject("SELECT COUNT(*) FROM oa_recruit_approval WHERE entity_type='application' AND entity_id=? AND action_code='waiver' AND status='pending'", Long.class, id) > 0)
            throw new ApiException(409, "该候选人已有提前验收申请正在审批");
        return application;
    }

    @Override @Transactional public void submitted(WorkflowActionContext context) {
        Map<String, Object> application = validateRequest(context.payload(), false, false);
        recruitment.revision(application, context.payload());
        jdbc.update("INSERT INTO oa_recruit_approval(workflow_request_id,entity_type,entity_id,action_code,revision,payload_json,create_by) VALUES(?,'application',?,'waiver',?,?,?)",
                context.requestId(), context.payload().get("entityId"), application.get("revision"), recruitment.json(context.payload()), AuthContext.userId());
        recruitment.event("application", num(application.get("id")), "waiver_submit", "申请客户提前验收 / 豁免保证期", Map.of("requestId", context.requestId(), "eventDate", text(context.payload().get("eventDate"))));
    }

    private Map<String, Object> pending(long requestId) {
        Map<String, Object> approval = recruitment.one("SELECT * FROM oa_recruit_approval WHERE workflow_request_id=? AND entity_type='application' AND action_code='waiver' FOR UPDATE", requestId);
        if (!"pending".equals(text(approval.get("status")))) throw new ApiException(409, "提前验收申请已结束或撤回");
        return approval;
    }

    @Override @Transactional public void validateCompletion(WorkflowActionContext context, String instance,
                                                              String task, boolean pass, String comment, Long operator) {
        Map<String, Object> approval = pending(context.requestId());
        if (num(approval.get("createBy")) == num(operator) && !WorkflowApprovalContext.allowsSelfApproval(operator))
            throw new ApiException(403, "不能审批本人提交的提前验收申请");
        limited(comment, 2000, "审批意见");
    }

    @Override @Transactional public void workflowStateChanged(WorkflowActionContext context, String instance,
                                                                String status, String task, String taskName) {
        if (!"审批未通过".equals(status)) {
            jdbc.update("UPDATE oa_recruit_approval SET instance_id=?,update_time=CURRENT_TIMESTAMP WHERE workflow_request_id=? AND status='pending'", instance, context.requestId());
            return;
        }
        Map<String, Object> approval = pending(context.requestId());
        jdbc.update("UPDATE oa_recruit_approval SET status='rejected',instance_id=?,update_time=CURRENT_TIMESTAMP WHERE workflow_request_id=?", instance, context.requestId());
        recruitment.event("application", num(approval.get("entityId")), "waiver_rejected", "客户提前验收申请已退回，保证期状态未改变", Map.of("requestId", context.requestId()));
    }

    @Override @Transactional public void withdrawn(WorkflowActionContext context, String instance, String task, String reason) {
        Map<String, Object> approval = pending(context.requestId());
        jdbc.update("UPDATE oa_recruit_approval SET status='withdrawn',instance_id=?,update_time=CURRENT_TIMESTAMP WHERE workflow_request_id=?",
                instance, context.requestId());
        recruitment.event("application", num(approval.get("entityId")), "waiver_withdrawn", reason, Map.of("requestId", context.requestId()));
    }

    @Override @Transactional public Object execute(WorkflowActionContext context) {
        Map<String, Object> approval = pending(context.requestId());
        Map<String, Object> application = validateRequest(context.payload(), false, true);
        recruitment.revision(application, context.payload());
        long applicationId = num(application.get("id"));
        long applicant = num(approval.get("createBy"));
        LocalDate eventDate = date(context.payload().get("eventDate"), "客户验收日期");
        long attachmentId = num(context.payload().get("attachmentId"));
        String reason = required(context.payload().get("reason"), 2000, "客户提前验收原因");
        jdbc.update("INSERT INTO oa_recruit_guarantee_handling(application_id,operation,event_date,amount,attachment_id,reason,operator_id) VALUES(?,'early_acceptance',?,0,?,?,?)",
                applicationId, eventDate, attachmentId, reason, applicant);
        int changed = jdbc.update("UPDATE oa_recruit_application SET stage='completed',guarantee_status='completed',revision=revision+1,update_time=CURRENT_TIMESTAMP WHERE id=? AND revision=? AND stage='guarantee' AND guarantee_status='active'",
                applicationId, application.get("revision"));
        if (changed != 1) throw new ApiException(409, "候选人保证期状态已变化，请核对后重新申请");
        jdbc.update("UPDATE oa_recruit_approval SET status='approved',update_time=CURRENT_TIMESTAMP WHERE workflow_request_id=?", context.requestId());
        recruitment.eventAs("application", applicationId, "early_acceptance", "审批通过：客户提前验收，保证期提前结案", Map.of("requestId", context.requestId(), "eventDate", eventDate.toString(), "attachmentId", attachmentId, "reason", reason), applicant);
        return Map.of("id", applicationId, "status", "completed", "eventDate", eventDate.toString());
    }
}
