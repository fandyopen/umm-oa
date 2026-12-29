package com.seal.oa.workflow;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.*;
import com.seal.oa.lowcode.LowCodeWorkflowService;
import com.seal.oa.recruitment.RecruitmentService;
import com.seal.oa.system.SystemService;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.seal.oa.recruitment.RecruitmentService.*;
@RestController @RequestMapping("/workflow/notices")
public class WorkflowNoticeController {
    private final RecruitmentService db;private final LowCodeWorkflowService engine;private final SystemService system;
    public WorkflowNoticeController(RecruitmentService db,LowCodeWorkflowService engine,SystemService system){this.db=db;this.engine=engine;this.system=system;}
    @PostMapping("/{id}/read") @Transactional public Map<String,Object> read(@PathVariable long id){
        var detail = detail(id);
        db.jdbc().update("UPDATE oa_todo SET status='done' WHERE id=? AND user_id=?",id,AuthContext.userId());
        return ApiResult.ok(detail);
    }
    public Map<String,Object> detail(long id) {
        var n=db.one("SELECT * FROM oa_todo WHERE id=? AND user_id=? AND tenant_id=? AND business_type='workflowNotice'",id,AuthContext.userId(),system.requireCurrentUser().tenantId());
        var requests=db.rows("SELECT w.process_task_id,w.process_instance_id FROM oa_workflow_request w WHERE w.id=? AND w.tenant_id=?",n.get("businessId"),n.get("tenantId"));
        if(requests.isEmpty())throw new ApiException(404,"提醒对应的流程不存在");
        var detail=engine.approvalDetail(text(requests.get(0).get("processTaskId")),num(n.get("tenantId")));detail.put("canApprove",false);detail.put("canHandle",false);detail.put("type","done");detail.put("approvalEditableFields",List.of());
        detail.put("nodeType","notify");detail.put("sourceTaskName",detail.get("taskName"));detail.put("taskName","结果知会");
        return detail;
    }
}
