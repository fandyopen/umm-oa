package com.seal.oa.dashboard;

import com.seal.oa.common.ApiResult;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.system.DataScopeService;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.ArrayList;
import java.util.List;

@RestController
public class DashboardController {

    private final JdbcTemplate jdbc;
    private final DataScopeService scopes;
    private final SystemService system;

    public DashboardController(JdbcTemplate jdbc, DataScopeService scopes, SystemService system) {
        this.jdbc = jdbc;
        this.scopes = scopes;
        this.system = system;
    }

    @GetMapping("/project/analysis/business/sale")
    public Map<String, Object> businessOpportunityChart() {
        List<Object> args = new ArrayList<>();
        args.add(system.requireCurrentUser().tenantId());
        String filter = scopes.userFilter(AuthContext.userId(), args);
        return ApiResult.ok(JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT COALESCE(o.stage, '未分类') AS name, COUNT(*) AS num
                FROM oa_business_opportunity o LEFT JOIN sys_user u ON u.user_id=o.owner_user_id AND u.tenant_id=o.tenant_id
                WHERE o.tenant_id=? %s
                GROUP BY COALESCE(o.stage, '未分类')
                ORDER BY num DESC
                """.formatted(filter), args.toArray())));
    }
}
