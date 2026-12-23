package com.seal.oa.delivery;

import com.seal.oa.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Shared business eligibility, independent of each module's user/data permissions.
 * Historical record queries deliberately do not use this rule. */
@Service
public class ProjectBusinessEligibility {
    private final JdbcTemplate jdbc;
    public ProjectBusinessEligibility(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private static final String SELECT="""
        SELECT p.id FROM oa_delivery_project p
        JOIN oa_crm_contract c ON c.id=p.contract_id AND c.tenant_id=p.tenant_id
        JOIN oa_merchant m ON m.id=p.customer_id AND m.tenant_id=p.tenant_id AND m.id=c.customer_id
        WHERE p.tenant_id=? AND p.deleted=0 AND p.status IN ('unassigned','pending','active','guarantee')
          AND c.deleted=0 AND c.effective_version>0 AND c.status='active'
        """;
    public Set<Long> ids(long tenant){return new HashSet<>(jdbc.queryForList(SELECT,Long.class,tenant));}
    public boolean eligible(long project,long tenant){return !jdbc.queryForList(SELECT+" AND p.id=?",Long.class,tenant,project).isEmpty();}
    public void require(long project,long tenant){
        // Lock project and contract while an authorized caller creates/links business records.
        if(jdbc.queryForList(SELECT+" AND p.id=? FOR UPDATE",Long.class,tenant,project).isEmpty())
            throw new ApiException(409,"该项目已暂停、结束或尚未生效，请选择有效履约中的项目");
    }
}
