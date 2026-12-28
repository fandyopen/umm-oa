package com.seal.oa.system;

import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/workflow/applications")
public class ApplicationCenterController {
    private final WorkflowManagementService workflows;
    private final SystemService system;
    private final JdbcTemplate jdbc;

    public ApplicationCenterController(WorkflowManagementService workflows, SystemService system, JdbcTemplate jdbc) {
        this.workflows = workflows;
        this.system = system;
        this.jdbc = jdbc;
    }

    @GetMapping
    public Map<String,Object> list() {
        return ApiResult.ok(workflows.center(system.requireCurrentUser()));
    }

    @GetMapping("/salary-options")
    public Map<String,Object> salaryOptions() {
        var user = system.requireCurrentUser();
        return ApiResult.ok(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT r.id,r.title FROM oa_workflow_request r JOIN oa_process_instance i ON i.id=r.process_instance_id
                WHERE r.tenant_id=? AND i.starter_id=? AND r.module_id=341901 AND r.action_code='offer_salary'
                    AND r.status='approved' AND i.tenant_id=r.tenant_id ORDER BY r.id DESC
                """,user.tenantId(),user.userId())));
    }

    public record Favorite(String key, boolean selected) {}

    @PutMapping("/favorite")
    public Map<String,Object> favorite(@RequestBody Favorite body) {
        workflows.favorite(system.requireCurrentUser(),body.key(),body.selected());
        return ApiResult.ok();
    }
}
