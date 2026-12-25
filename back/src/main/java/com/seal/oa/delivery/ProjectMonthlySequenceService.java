package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Project fulfillment precedes the customer bill; HR payroll is a downstream process. */
@Service
public class ProjectMonthlySequenceService {
    private final JdbcTemplate jdbc;
    public ProjectMonthlySequenceService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public boolean completed(long project,long tenant,String month){
        return jdbc.queryForObject("SELECT COUNT(*) FROM oa_project_monthly_fulfillment WHERE project_id=? AND tenant_id=? AND service_month=? AND status='completed'",Integer.class,project,tenant,month)>0;
    }
    public Map<String,Object> statement(long project,long tenant,String month){
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT s.id,s.status FROM oa_crm_contract_monthly_settlement s JOIN oa_delivery_project p ON p.id=s.project_id AND p.contract_id=s.contract_id WHERE s.project_id=? AND p.tenant_id=? AND s.service_month=? AND s.status<>'void' ORDER BY s.create_time DESC,s.id DESC LIMIT 1",project,tenant,month));
        return rows.isEmpty()?Map.of():rows.get(0);
    }
    public String payrollBlock(long project,long tenant,String month){
        if(!completed(project,tenant,month))return "请先在项目空间完成 "+month+" 月度履约，人事才能根据该月员工工资资料生成工资";
        return "";
    }
    public void requirePayroll(long project,long tenant,String month){String reason=payrollBlock(project,tenant,month);if(!reason.isBlank())throw new ApiException(409,reason);}
}
