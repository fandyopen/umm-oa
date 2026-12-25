package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import java.util.*;

/** Carries table identities only; business row contents and SQL are never returned. */
public final class CustomerCleanupBlockedException extends ApiException {
    private final Map<String,Object> details;
    public CustomerCleanupBlockedException(long customer,String phase,List<Map<String,Object>> blockers){
        super(409,"清理未完成，本次操作已回滚。阻塞表："+blockers.stream().map(row->row.get("label")+"（"+row.get("table")+"）").distinct().limit(6).collect(java.util.stream.Collectors.joining("、")));
        details=Map.of("type","customerCleanupBlocked","customerId",customer,"phase",phase,"rolledBack",true,"blockers",blockers);
    }
    public Map<String,Object> details(){return details;}
}
