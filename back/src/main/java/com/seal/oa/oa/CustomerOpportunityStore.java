package com.seal.oa.oa;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.system.SystemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 商机对外使用 JSON 中的业务编号。旧数据的表主键、business_key 与业务编号可能不同。 */
@Service
public class CustomerOpportunityStore {
    static final String MODULE = "/project/business/list";
    private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SystemService system;

    CustomerOpportunityStore(JdbcTemplate jdbc, ObjectMapper mapper, SystemService system) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.system = system;
    }

    static long id(Object value) {
        try { return Long.parseLong(String.valueOf(value)); }
        catch (NumberFormatException ignored) { return 0; }
    }

    static String stage(Map<String,Object> item) {
        if (item == null) return "";
        String status = Objects.toString(item.get("statusLabel"), "");
        if ("已赢单".equals(status) || "已输单".equals(status)) return status.substring(1);
        for (String key : List.of("stage","businessState")) {
            String value = Objects.toString(item.get(key), "");
            if (!value.isBlank()) return value;
        }
        if (item.get("sealBusinessStages") instanceof List<?> history && !history.isEmpty()
                && history.get(history.size()-1) instanceof Map<?,?> last)
            return Objects.toString(last.get("state"), "初步接洽");
        return "初步接洽";
    }

    static boolean ended(Map<String,Object> item) {
        return Set.of("赢单","输单").contains(stage(item));
    }

    // 已合并的客户按最新轮次取值。旧数据优先进行中，再按业务编号取最新。
    static Map<Long,Map<String,Object>> current(Collection<Map<String,Object>> rows) {
        var result = new LinkedHashMap<Long,Map<String,Object>>();
        for (var row : rows) {
            long customer = id(row.get("customerId"));
            if (customer <= 0) continue;
            result.merge(customer, row, (a,b) -> {
                boolean aUnified=Boolean.TRUE.equals(a.get("unifiedCustomer"));
                boolean bUnified=Boolean.TRUE.equals(b.get("unifiedCustomer"));
                if (aUnified!=bUnified) return aUnified ? a : b;
                if (!aUnified && ended(a) != ended(b)) return ended(a) ? b : a;
                return id(a.get("id")) >= id(b.get("id")) ? a : b;
            });
        }
        return result;
    }

    static List<Map<String,Object>> currentAndStandalone(List<Map<String,Object>> rows) {
        var active = current(rows);
        return rows.stream().filter(r -> active.getOrDefault(id(r.get("customerId")),r) == r).toList();
    }

    Map<String,Object> parse(Object json) {
        try { return mapper.readValue(String.valueOf(json), MAP); }
        catch (Exception ex) { throw new ApiException(409,"商机记录格式异常，请先核对历史数据"); }
    }

    private long tenant() { return system.requireCurrentUser().tenantId(); }

    private Map<Long,Map<String,Object>> records() {
        var result = new LinkedHashMap<Long,Map<String,Object>>();
        for (var raw : jdbc.queryForList("""
                SELECT id,payload_json,create_by,create_time FROM biz_record
                WHERE tenant_id=? AND module=? ORDER BY id DESC
                """, tenant(), MODULE)) {
            var row = parse(raw.get("payload_json"));
            row.putIfAbsent("id", raw.get("id"));
            row.putIfAbsent("createBy", raw.get("create_by"));
            row.putIfAbsent("createTime", raw.get("create_time"));
            result.put(id(raw.get("id")), row);
        }
        return result;
    }

    List<Map<String,Object>> all() { return new ArrayList<>(records().values()); }

    Map<String,Object> customer(long customerId) {
        var rows = JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT m.id,m.name,m.owner_user_id,m.owner_user_name,m.public_pool,m.status,u.dept_id
                FROM oa_merchant m LEFT JOIN sys_user u ON u.user_id=m.owner_user_id
                WHERE m.tenant_id=? AND m.id=? FOR UPDATE
                """,tenant(),customerId));
        if (rows.isEmpty()) throw new ApiException(404,"客户不存在");
        return rows.get(0);
    }

    static void align(Map<String,Object> row, Map<String,Object> customer) {
        row.put("customerId", customer.get("id"));
        row.put("customerName", customer.get("name"));
        if (Boolean.TRUE.equals(row.get("unifiedCustomer"))) row.put("name", customer.get("name"));
        row.put("ownerUserId", customer.get("ownerUserId"));
        row.put("ownerUserName", customer.get("ownerUserName"));
        row.put("deptId", customer.get("deptId"));
        row.put("publicPool",customer.get("publicPool"));
    }

    // Only update the exact physical row. A LIKE on payload_json can also match IDs of attachments and stages.
    private long storageId(long businessId, Map<Long,Map<String,Object>> records) {
        var ids = records.entrySet().stream().filter(e -> id(e.getValue().get("id")) == businessId)
                .map(Map.Entry::getKey).toList();
        if (ids.isEmpty()) throw new ApiException(404,"商机不存在");
        if (ids.size() != 1) throw new ApiException(409,"商机编号重复，请先核对数据");
        return ids.get(0);
    }

    Map<String,Object> locked(long businessId) {
        long key = storageId(businessId, records());
        var rows = jdbc.queryForList("SELECT payload_json FROM biz_record WHERE tenant_id=? AND module=? AND id=? FOR UPDATE",
                String.class,tenant(),MODULE,key);
        if (rows.isEmpty()) throw new ApiException(404,"商机不存在");
        var item = parse(rows.get(0));
        item.putIfAbsent("id",key);
        if(id(item.get("id")) != businessId) throw new ApiException(409,"商机已变化，请刷新重试");
        return item;
    }

    void save(Map<String,Object> item) {
        long key = storageId(id(item.get("id")), records());
        String json;
        try { json = mapper.writeValueAsString(item); }
        catch (Exception ex) { throw new ApiException(400,"商机数据保存失败"); }
        jdbc.update("UPDATE biz_record SET payload_json=?,update_time=CURRENT_TIMESTAMP WHERE tenant_id=? AND module=? AND id=?",
                json,tenant(),MODULE,key);
    }

    void delete(long businessId) {
        long key = storageId(businessId,records());
        jdbc.update("DELETE FROM biz_record WHERE tenant_id=? AND module=? AND id=?",tenant(),MODULE,key);
    }
}
