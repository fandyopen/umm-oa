package com.seal.oa.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.oa.ContractServiceType;
import com.seal.oa.common.JdbcGeneratedKeys;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.*;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Account-specific data maintenance. All SQL identifiers originate in JDBC metadata. */
@Service
public class DataTableService {
    record CleanupTable(String name,List<String> keys,Set<String> columns){}
    // Business cleanup calls these package-private methods only after its super-admin gate.
    // Avoid reloading the authenticated user for every table in the catalog.
    CleanupTable cleanupTable(String name){var t=cleanupTableDefinition(name);return new CleanupTable(name,List.copyOf(t.keys),Set.copyOf(t.columns.keySet()));}
    List<DataTableRegistry.Relation> cleanupRelations(){return List.copyOf(catalog().relations);}
    List<Map<String,Object>> cleanupRows(String name,String column,Object value,boolean lock){
        return cleanupRows(name,column,value,lock,admin().tenantId());
    }
    List<Map<String,Object>> cleanupRows(String name,String column,Object value,boolean lock,long tenant){
        var t=cleanupTableDefinition(name);var args=new ArrayList<Object>();String where=scope(t,"d",new HashSet<>(),tenant);
        if(where==null)throw new ApiException(403,"此表的企业归属尚未登记，暂仅开放结构查看");
        if(column!=null){var c=t.columns.get(column);if(c==null)return List.of();where+=" AND d."+q(column)+"=?";args.add(convert(c,value));}
        return jdbc.queryForList("SELECT "+select(t)+" FROM "+q(name)+" d WHERE "+where+" ORDER BY "+t.keys.stream().map(k->"d."+q(k)).collect(Collectors.joining(","))+" LIMIT 5001"+(lock?" FOR UPDATE":""),args.toArray());
    }
    List<Map<String,Object>> businessRowsByIds(String name,List<Long> ids,long tenant){
        if(ids.isEmpty())return List.of();var t=cleanupTableDefinition(name);String where=scope(t,"d",new HashSet<>(),tenant);
        if(where==null)throw new ApiException(403,"此表的企业归属尚未登记");
        String sql="SELECT "+select(t)+" FROM "+q(name)+" d WHERE "+where+" AND NOT "+deletionMarker(name,"d")+" AND d.id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";
        return BusinessCleanupScope.raw(()->jdbc.queryForList(sql,ids.toArray()));
    }
    Map<String,Object> cleanupSnapshot(String name,Map<String,Object> row){return snapshot(cleanupTableDefinition(name),row);}
    void cleanupDelete(String name,Map<String,Object> row){var t=cleanupTableDefinition(name);var args=new ArrayList<Object>();var key=new LinkedHashMap<String,Object>();for(String k:t.keys)key.put(k,row.get(k));String where=keyWhere(t,key,args).replace("d.","");jdbc.update("DELETE FROM "+q(name)+" WHERE "+where,args.toArray());if(BusinessRecordRegistry.TABLES.contains(name)){jdbc.update("DELETE FROM sys_business_record_archive WHERE table_name=? AND record_id=?",name,String.valueOf(row.get("id")));jdbc.update("DELETE FROM sys_business_record_creator WHERE table_name=? AND record_id=?",name,row.get("id"));}}
    Set<String> cleanupExistingTables(){return Set.copyOf(catalog().tables.keySet());}
    private String deletionMarker(String table,String alias){
        String key=alias+"."+q(BusinessCleanupSql.key(table));
        String marker="EXISTS (SELECT 1 FROM sys_business_deleted_record z WHERE z.table_name='"+table+"' AND "+BusinessCleanupSql.idEquals("z.record_id",key)+")";
        if(BusinessRecordRegistry.TABLES.contains(table))marker="("+marker+" OR EXISTS (SELECT 1 FROM sys_business_record_archive z WHERE z.table_name='"+table+"' AND "+BusinessCleanupSql.idEquals("z.record_id",key)+"))";
        return marker;
    }
    long cleanupCount(String name,List<DataPageRegistry.Filter> filters,boolean deleted){
        var t=cleanupTableDefinition(name);var args=new ArrayList<Object>();String where=requiredScope(t)+fixedFilters(t,filters,args);
        where+=" AND "+(deleted?"":"NOT ")+deletionMarker(name,"d");
        if(name.equals("oa_hr_employee"))where+=" AND EXISTS (SELECT 1 FROM sys_user member WHERE member.user_id=d.user_id AND "+MemberIdentity.condition("member")+")";
        return jdbc.queryForObject("SELECT COUNT(*) FROM "+q(name)+" d WHERE "+where,Long.class,args.toArray());
    }
    record CleanupCounts(long normal,long deleted){}
    CleanupCounts cleanupCounts(String name,List<DataPageRegistry.Filter> filters,long tenant){
        var t=cleanupTableDefinition(name);var args=new ArrayList<Object>();String where=scope(t,"d",new HashSet<>(),tenant)+fixedFilters(t,filters,args);
        if(name.equals("oa_hr_employee"))where+=" AND EXISTS (SELECT 1 FROM sys_user member WHERE member.user_id=d.user_id AND "+MemberIdentity.condition("member")+")";
        String tombstone=deletionMarker(name,"d");
        Map<String,Object> row=jdbc.queryForMap("SELECT COALESCE(SUM(CASE WHEN "+tombstone+" THEN 0 ELSE 1 END),0) AS normal_count,COALESCE(SUM(CASE WHEN "+tombstone+" THEN 1 ELSE 0 END),0) AS deleted_count FROM "+q(name)+" d WHERE "+where,args.toArray());
        return new CleanupCounts(((Number)row.get("normalCount")!=null?(Number)row.get("normalCount"):((Number)row.get("normal_count"))).longValue(),((Number)row.get("deletedCount")!=null?(Number)row.get("deletedCount"):((Number)row.get("deleted_count"))).longValue());
    }
    List<Map<String,Object>> cleanupQueryRows(String name,List<DataPageRegistry.Filter> filters,String state,String keyword){
        var t=cleanupTableDefinition(name);var args=new ArrayList<Object>();String where=requiredScope(t)+fixedFilters(t,filters,args);
        if(!state.equals("all"))where+=" AND "+(state.equals("deleted")?"":"NOT ")+deletionMarker(name,"d");
        if(!keyword.isBlank()){
            String value="%"+keyword.replace("!","!!").replace("%","!%").replace("_","!_")+"%";var terms=new ArrayList<String>();
            for(var c:t.columns.values())if(!hidden(t,c)&&Set.of("string","text","number").contains(kind(c))){terms.add("LOWER(CAST(d."+q(c.name)+" AS CHAR(2000))) LIKE ? ESCAPE '!'");args.add(value.toLowerCase(Locale.ROOT));}
            for(var ref:new String[][]{{"customer_id","oa_merchant","id","name"},{"merchant_id","oa_merchant","id","name"},{"contract_id","oa_crm_contract","id","name"},{"project_id","oa_delivery_project","id","name"},{"user_id","sys_user","user_id","nick_name"},{"user_id","sys_user","user_id","phonenumber"},{"talent_id","oa_recruit_talent","id","name"},{"job_id","oa_recruit_job","id","title"}})if(t.columns.containsKey(ref[0])){
                terms.add("EXISTS (SELECT 1 FROM "+q(ref[1])+" cleanup_label WHERE cleanup_label."+q(ref[2])+"=d."+q(ref[0])+" AND LOWER(cleanup_label."+q(ref[3])+") LIKE ? ESCAPE '!')");args.add(value.toLowerCase(Locale.ROOT));
            }
            if(!terms.isEmpty())where+=" AND ("+String.join(" OR ",terms)+")";
        }
        String sort=t.columns.containsKey("create_time")?"create_time":t.keys.get(0);
        return jdbc.queryForList("SELECT "+select(t)+" FROM "+q(name)+" d WHERE "+where+" ORDER BY d."+q(sort)+" DESC LIMIT 5001",args.toArray());
    }
    private final JdbcTemplate jdbc;
    private final SystemService system;
    private final ObjectMapper json;
    private final PasswordEncoder passwords;
    private final ContractServiceDictionaryService contractDictionary;
    private volatile Catalog cached;
    private record Column(String name, String label, int type, String typeName, int size, int scale,
                          boolean nullable, boolean auto, boolean generated, String defaultValue) {}
    private record Table(String name, String remarks, LinkedHashMap<String, Column> columns, List<String> keys) {}
    private record Catalog(Map<String, Table> tables, List<DataTableRegistry.Relation> relations, long time) {}

    public DataTableService(JdbcTemplate jdbc, SystemService system, ObjectMapper json, PasswordEncoder passwords, ContractServiceDictionaryService contractDictionary) {
        this.jdbc = jdbc; this.system = system; this.json = json; this.passwords = passwords; this.contractDictionary = contractDictionary;
    }
    private SystemService.UserAccount admin() {
        if (AuthContext.get() == null) throw new ApiException(401, "请先登录");
        var user = system.requireCurrentUser();
        if (!system.isUnrestricted(user.userId())) throw new ApiException(403, "数据表管理仅限系统超级管理员使用");
        return user;
    }
    private boolean fullMaintenance() {
        // Resolve the account from the authenticated user ID, never from a submitted username/phone.
        return "13610316814".equals(admin().username());
    }
    private static String q(String name) {
        if (name == null || !name.matches("[a-zA-Z_][a-zA-Z0-9_]*")) throw new ApiException(400, "无效的表或字段");
        return "`" + name + "`";
    }
    private synchronized Catalog catalog() {
        if (cached != null && System.currentTimeMillis() - cached.time < 30000) return cached;
        cached = jdbc.execute((ConnectionCallback<Catalog>) connection -> {
            var meta = connection.getMetaData();
            String db = connection.getCatalog(), schema = connection.getSchema();
            Map<String, Table> tables = new TreeMap<>();
            List<DataTableRegistry.Relation> relations = new ArrayList<>();
            try (var rs = meta.getTables(db, schema, "%", new String[]{"TABLE", "BASE TABLE"})) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT);
                    if (!name.matches("[a-z_][a-z0-9_]*")) continue;
                    tables.put(name, new Table(name, rs.getString("REMARKS"), new LinkedHashMap<>(), new ArrayList<>()));
                }
            }
            for (Table table : tables.values()) {
                try (var rs = meta.getColumns(db, schema, table.name, "%")) {
                    while (rs.next()) {
                        String name = rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT);
                        table.columns.put(name, new Column(name, DataTableRegistry.fieldLabel(name, rs.getString("REMARKS")),
                            rs.getInt("DATA_TYPE"), rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"),
                            rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls, "YES".equals(rs.getString("IS_AUTOINCREMENT")),
                            "YES".equals(rs.getString("IS_GENERATEDCOLUMN")), rs.getString("COLUMN_DEF")));
                    }
                }
                TreeMap<Integer, String> keys = new TreeMap<>();
                try (var rs = meta.getPrimaryKeys(db, schema, table.name)) {
                    while (rs.next()) keys.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
                table.keys.addAll(keys.values());
                try (var rs = meta.getImportedKeys(db, schema, table.name)) {
                    while (rs.next()) {
                        // This nullable origin serves old workflows. Project ownership is the unique adoption row;
                        // cleaning an old project must preserve a source used by other projects.
                        if(table.name.equals("oa_project_handover")&&rs.getString("FKCOLUMN_NAME").equalsIgnoreCase("project_id")&&rs.getShort("DELETE_RULE")==DatabaseMetaData.importedKeySetNull)continue;
                        relations.add(new DataTableRegistry.Relation(table.name, rs.getString("FKCOLUMN_NAME").toLowerCase(Locale.ROOT),
                            rs.getString("PKTABLE_NAME").toLowerCase(Locale.ROOT), rs.getString("PKCOLUMN_NAME").toLowerCase(Locale.ROOT)));
                    }
                }
            }
            for (var r : DataTableRegistry.RELATIONS) {
                if (tables.containsKey(r.table()) && tables.containsKey(r.target()) && tables.get(r.table()).columns.containsKey(r.column())
                    && tables.get(r.target()).columns.containsKey(r.targetColumn()) && !relations.contains(r)) relations.add(r);
            }
            return new Catalog(tables, relations, System.currentTimeMillis());
        });
        return cached;
    }
    private Table table(String name) {
        admin(); q(name);
        Table t = cleanupTableDefinition(name);
        if (t == null) throw new ApiException(404, "数据表不存在");
        return t;
    }
    private Table cleanupTableDefinition(String name) {
        q(name);
        Table t = catalog().tables.get(name);
        if (t == null) throw new ApiException(404, "数据表不存在");
        return t;
    }
    /* A table without a proven tenant path is never implicitly treated as global. */
    private String scope(Table t, String alias, Set<String> visited, long tenant) {
        if (!visited.add(t.name)) return null;
        if (t.columns.containsKey("tenant_id")) return alias + ".`tenant_id`=" + tenant;
        if (DataTableRegistry.GLOBAL.contains(t.name)) return "1=1";
        // Customer ownership is authoritative. Optional contract/job links must not make
        // manual financial records disappear, or select an unrelated tenant scope.
        if (Set.of("oa_finance_record","oa_finance_receivable","oa_finance_collection","oa_recruit_job").contains(t.name) && t.columns.containsKey("customer_id"))
            return "EXISTS (SELECT 1 FROM oa_merchant " + alias + "m WHERE " + alias + "m.id=" + alias + ".customer_id AND " + alias + "m.tenant_id=" + tenant + ")";
        if (t.name.equals("oa_finance_history")) {
            List<String> terms = new ArrayList<>();
            for (var e : Map.of("record","oa_finance_record","receivable","oa_finance_receivable","collection","oa_finance_collection").entrySet()) {
                Table parent = catalog().tables.get(e.getValue()); if (parent == null) continue;
                String pa = alias + "h", ps = scope(parent,pa,new HashSet<>(visited),tenant);
                if (ps != null) terms.add("(" + alias + ".`entity_type`='" + e.getKey() + "' AND EXISTS (SELECT 1 FROM " + q(parent.name) + " " + pa + " WHERE " + pa + ".`id`=" + alias + ".`entity_id` AND " + ps + "))");
            }
            return terms.isEmpty() ? null : "(" + String.join(" OR ",terms) + ")";
        }
        // Attachments and audit events can have no employee ID (e.g. payroll files).
        String owner = switch(t.name) {case "oa_hr_attachment", "oa_hr_payroll", "oa_hr_attendance_batch", "oa_recruit_approval" -> "create_by"; case "oa_hr_history", "oa_recruit_event" -> "operator_id"; default -> null;};
        if (owner != null) return "EXISTS (SELECT 1 FROM sys_user " + alias + "u WHERE " + alias + "u.user_id=" + alias + "." + q(owner) + " AND " + alias + "u.tenant_id=" + tenant + ")";
        for (var r : catalog().relations) {
            if (!r.table().equals(t.name) || visited.contains(r.target())) continue;
            Table parent = catalog().tables.get(r.target());
            String pa = alias + "p", parentScope = scope(parent, pa, new HashSet<>(visited),tenant);
            if (parentScope != null && !"1=1".equals(parentScope))
                return "EXISTS (SELECT 1 FROM " + q(parent.name) + " " + pa + " WHERE " + pa + "." + q(r.targetColumn()) + "=" + alias + "." + q(r.column()) + " AND " + parentScope + ")";
        }
        return null;
    }
    private String scope(Table t) { return scope(t, "d", new HashSet<>(),admin().tenantId()); }
    private String requiredScope(Table t) {
        String sql = scope(t);
        if (sql == null) throw new ApiException(403, "此表的企业归属尚未登记，暂仅开放结构查看");
        return sql;
    }
    private boolean hidden(Table t, Column c) {
        return DataTableRegistry.sensitive(c.name) || (t.name.equals("sys_config") && c.name.equals("config_value"))
            || Set.of(Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB).contains(c.type);
    }
    private Set<String> editable(Table t) {
        return writable(t,false,fullMaintenance());
    }
    private Set<String> writable(Table t, boolean create, boolean full) {
        if (full) return t.columns.values().stream()
            .filter(c -> !c.auto && !c.generated && !c.name.equals("tenant_id") && (create || !t.keys.contains(c.name)))
            .filter(c -> !Set.of(Types.BINARY,Types.VARBINARY,Types.LONGVARBINARY,Types.BLOB).contains(c.type))
            .map(c -> c.name).collect(Collectors.toSet());
        return DataTableRegistry.EDITABLE.getOrDefault(t.name, Set.of()).stream()
            .filter(t.columns::containsKey).filter(n -> !t.keys.contains(n) && !hidden(t, t.columns.get(n))).collect(Collectors.toSet());
    }
    private boolean canCreate(Table t, boolean full) {
        return !t.keys.isEmpty() && (full || DataTableRegistry.CRUD.contains(t.name)) && !t.keys.contains("tenant_id");
    }
    private boolean canDelete(Table t, boolean full) {
        if(Set.of("sys_business_cleanup_history","sys_business_deleted_record","sys_business_record_creator","sys_business_record_archive","sys_business_record_deletion_history").contains(t.name))return false;
        return !t.keys.isEmpty() && (full || DataTableRegistry.CRUD.contains(t.name));
    }
    public List<Map<String,Object>> list() {
        long tenant = admin().tenantId();
        List<Map<String,Object>> result = new ArrayList<>();
        for (var t : catalog().tables.values()) {
            var desc = DataTableRegistry.describe(t.name, t.remarks);
            String scope = scope(t,"d",new HashSet<>(),tenant);
            Map<String,Object> item = new LinkedHashMap<>();
            item.put("name", t.name); item.put("label", desc.label()); item.put("group", desc.group()); item.put("core", desc.core());
            item.put("business", desc.route()); item.put("registered", DataTableRegistry.TABLES.containsKey(t.name));
            item.put("legacy", DataTableRegistry.LEGACY.contains(t.name)); item.put("readable", scope != null);
            item.put("scope", scope == null ? "企业归属待登记" : DataTableRegistry.GLOBAL.contains(t.name) ? "全局共享" : "当前企业");
            item.put("count", scope == null ? null : jdbc.queryForObject("SELECT COUNT(*) FROM " + q(t.name) + " d WHERE " + scope, Long.class));
            item.put("editable", !t.keys.isEmpty() && !editable(t).isEmpty()); result.add(item);
        }
        return result;
    }
    public Map<String,Object> detail(String name) {
        Table t = table(name); boolean full = fullMaintenance();
        Set<String> edit = writable(t,false,full), create = writable(t,true,full);
        var columns = t.columns.values().stream().map(c -> {
            Map<String,Object> m = new LinkedHashMap<>();
            m.put("name",c.name); m.put("label",c.label); m.put("type",c.typeName); m.put("size",c.size); m.put("scale",c.scale);
            m.put("nullable",c.nullable); m.put("auto",c.auto); m.put("defaultValue",c.defaultValue); m.put("primary",t.keys.contains(c.name));
            m.put("sensitive",hidden(t,c)); m.put("writeOnly",hidden(t,c) && full && create.contains(c.name));
            m.put("editable",!t.keys.isEmpty() && edit.contains(c.name)); m.put("createEditable",canCreate(t,full) && create.contains(c.name));
            m.put("immutable", !full && (c.name.equals("merchant_id") || c.name.equals("dict_type")));
            m.put("kind",kind(c)); return m;
        }).toList();
        return Map.of("columns",columns,"keys",t.keys,"createAllowed",canCreate(t,full),"fullMaintenance",full,
            "editAllowed",!edit.isEmpty() && !t.keys.isEmpty(),"deleteAllowed",canDelete(t,full),
            "relations",catalog().relations.stream().filter(r -> r.table().equals(name) || r.target().equals(name)).map(r ->
                Map.of("table",r.table(),"column",r.column(),"target",r.target(),"targetColumn",r.targetColumn())).toList());
    }
    private String kind(Column c) {
        return switch (c.type) {
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT, Types.DECIMAL, Types.NUMERIC, Types.FLOAT, Types.REAL, Types.DOUBLE -> "number";
            case Types.DATE -> "date";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "datetime";
            case Types.BOOLEAN, Types.BIT -> "boolean";
            default -> c.size > 500 || c.type == Types.CLOB || c.type == Types.LONGVARCHAR ? "text" : "string";
        };
    }
    private String select(Table t) {
        // Hidden values participate in concurrency checks but never leave the service.
        return t.columns.values().stream().filter(c -> !Set.of(Types.BINARY,Types.VARBINARY,Types.LONGVARBINARY,Types.BLOB).contains(c.type))
            .map(c -> "d." + q(c.name)).collect(Collectors.joining(","));
    }
    private Column visibleColumn(Table t, String name) {
        Column c = t.columns.get(name);
        if (c == null || hidden(t,c)) throw new ApiException(400,"无效或不可查询的字段");
        return c;
    }
    public List<Map<String,Object>> pages() {
        long tenant = admin().tenantId();
        var modules = jdbc.queryForList("SELECT module_id,parent_id,module_name,component,path FROM sys_module WHERE tenant_id=? ORDER BY module_id",tenant);
        Map<String,Map<String,Object>> byId = new HashMap<>();
        modules.forEach(m -> byId.put(m.get("module_id").toString(),m));
        List<Map<String,Object>> result = new ArrayList<>();
        for (var p : DataPageRegistry.PAGES.values()) {
            Table t = catalog().tables.get(p.table());
            if (t == null || p.filters().stream().anyMatch(f -> !t.columns.containsKey(f.field()))) continue;
            Map<String,Object> item = new LinkedHashMap<>();
            item.put("key",p.key()); item.put("title",p.title()); item.put("component",p.component());
            item.put("table",p.table()); item.put("note",p.note()); item.put("route",p.route());
            item.put("filters",p.filters());
            List<Map<String,Object>> sources = new ArrayList<>();
            sources.add(Map.of("table",p.table(),"role","主数据来源","note",p.note(),"label",DataTableRegistry.describe(p.table(),"").label()));
            for (var s : p.sources()) if (catalog().tables.containsKey(s.table()))
                sources.add(Map.of("table",s.table(),"role",s.role(),"note",s.note(),"label",DataTableRegistry.describe(s.table(),"").label()));
            item.put("sources",sources);
            // Resolve renames from stable components. Never guess a source from the submitted title.
            for (var m : modules) if (p.component().equals(Objects.toString(m.get("component"),""))) {
                LinkedList<String> names = new LinkedList<>(), paths = new LinkedList<>();
                Set<String> seen = new HashSet<>(); Map<String,Object> current = m;
                while (current != null && seen.add(current.get("module_id").toString())) {
                    names.addFirst(Objects.toString(current.get("module_name"),""));
                    String path = Objects.toString(current.get("path"),"");
                    paths.addFirst(path); if (path.startsWith("/")) break;
                    current = byId.get(Objects.toString(current.get("parent_id"),""));
                }
                item.put("currentTitle",String.join(" / ",names));
                String route = String.join("/",paths).replaceAll("/+","/");
                // DataPageRegistry stores the real front-end route. The module path is only
                // a fallback; replacing an explicit route here sends summary pages to the
                // wrong sibling menu (for example, a department board to the project list).
                if (!route.isBlank() && Objects.toString(item.get("route"),"").isBlank()) item.put("route",route.startsWith("/") ? route : "/"+route);
                break;
            }
            item.put("readable",scope(t,"d",new HashSet<>(),tenant) != null); result.add(item);
        }
        return result;
    }
    private DataPageRegistry.Page page(String key, Table t) {
        var p = DataPageRegistry.PAGES.get(key);
        if (p == null || !p.table().equals(t.name)) throw new ApiException(400,"业务页面与数据表不匹配");
        return p;
    }
    private String fixedFilters(Table t, List<DataPageRegistry.Filter> filters, List<Object> args) {
        String sql = "";
        for (var f : filters) {
            Column c = visibleColumn(t,f.field());
            String col = "d." + q(c.name);
            if (f.op().equals("in")) {
                sql += " AND " + col + " IN (" + String.join(",",Collections.nCopies(f.values().size(),"?")) + ")";
                f.values().forEach(v -> args.add(convert(c,v)));
            } else {
                sql += " AND " + col + (f.op().equals("ne") ? "<>?" : "=?"); args.add(convert(c,f.values().get(0)));
            }
        }
        return sql;
    }
    private record Related(String id, Table table, String column, Object value, List<DataPageRegistry.Filter> filters, String note) {}
    private List<Related> relations(Table t, Map<String,Object> row) {
        Map<String,Related> result = new LinkedHashMap<>();
        for (var r : catalog().relations) {
            if (r.table().equals(t.name)) addRelated(result,"parent:"+r.table()+":"+r.column(),r.target(),r.targetColumn(),row.get(r.column()),List.of(),r.column()+" → "+r.targetColumn());
            if (r.target().equals(t.name)) addRelated(result,"child:"+r.table()+":"+r.column(),r.table(),r.column(),row.get(r.targetColumn()),List.of(),r.column()+" = 本条 "+r.targetColumn());
        }
        String entity = switch(t.name) { case "oa_finance_record" -> "record"; case "oa_finance_receivable" -> "receivable"; case "oa_finance_collection" -> "collection"; default -> ""; };
        if (!entity.isEmpty()) addRelated(result,"finance-history","oa_finance_history","entity_id",row.get("id"),
            List.of(new DataPageRegistry.Filter("entity_type","eq",List.of(entity))),"entity_type="+entity+" 且 entity_id=本条 ID");
        if (t.name.equals("oa_finance_record")) addRelated(result,"receipt-allocations","oa_commission_allocation","receipt_id",row.get("receipt_id"),List.of(),"使用本条 receipt_id 关联实际到账的提成分配");
        return new ArrayList<>(result.values());
    }
    private void addRelated(Map<String,Related> result, String id, String table, String column, Object value, List<DataPageRegistry.Filter> filters, String note) {
        Table target = catalog().tables.get(table);
        if (value != null && target != null && target.columns.containsKey(column) && !hidden(target,target.columns.get(column)) && scope(target) != null)
            result.put(id,new Related(id,target,column,value,filters,note));
    }
    private Map<String,Object> relationContext(String table, Map<String,Object> body, String id) {
        return Map.of("table",table,"key",object(body,"key"),"version",Objects.toString(body.get("version"),""),"relation",id);
    }
    private Related relatedScope(Table target, String encoded) {
        Map<String,Object> context;
        try { context = json.readValue(encoded,new TypeReference<>() {}); }
        catch (Exception e) { throw new ApiException(400,"关联定位格式错误"); }
        Table origin = table(Objects.toString(context.get("table"),""));
        var row = current(origin,context,false);
        return relations(origin,row).stream().filter(r -> r.id.equals(context.get("relation")) && r.table.name.equals(target.name))
            .findFirst().orElseThrow(() -> new ApiException(400,"关联定位与数据表不匹配"));
    }
    public List<Map<String,Object>> related(String name, Map<String,Object> body) {
        Table t = table(name); var row = current(t,body,false);
        List<Map<String,Object>> result = new ArrayList<>();
        for (var r : relations(t,row)) {
            var context = relationContext(name,body,r.id);
            Map<String,Object> item = new LinkedHashMap<>();
            item.put("id",r.id); item.put("table",r.table.name); item.put("label",DataTableRegistry.describe(r.table.name,"").label());
            item.put("note",r.note); item.put("context",context);
            var data = rows(r.table.name,Map.of("relationContext",stringify(context),"size","5"));
            item.putAll(data); result.add(item);
        }
        return result;
    }
    public Map<String,Object> rows(String name, Map<String,String> query) {
        Table t = table(name); String where = requiredScope(t); List<Object> args = new ArrayList<>();
        if (query.containsKey("pageKey") && !query.get("pageKey").isBlank()) where += fixedFilters(t,page(query.get("pageKey"),t).filters(),args);
        if (query.containsKey("relationContext") && !query.get("relationContext").isBlank()) {
            var r = relatedScope(t,query.get("relationContext"));
            where += " AND d."+q(r.column)+"=?"; args.add(convert(t.columns.get(r.column),r.value));
            where += fixedFilters(t,r.filters,args);
        }
        if (query.containsKey("filters") && !query.get("filters").isBlank()) {
            List<Map<String,Object>> filters;
            try { filters = json.readValue(query.get("filters"),new TypeReference<>() {}); }
            catch (Exception e) { throw new ApiException(400,"筛选格式错误"); }
            if (filters.size() > 8) throw new ApiException(400,"最多设置8个筛选条件");
            for (var f : filters) {
                Column c = visibleColumn(t, Objects.toString(f.get("field"),"")); String col = "d." + q(c.name);
                String op = Objects.toString(f.get("op"),"eq");
                if (op.equals("null") || op.equals("notnull")) { where += " AND " + col + (op.equals("null") ? " IS NULL" : " IS NOT NULL"); continue; }
                if (op.equals("contains")) {
                    if (!Set.of("string","text").contains(kind(c))) throw new ApiException(400,"包含筛选仅支持文本字段");
                    String v = Objects.toString(f.get("value"),"").replace("!","!!").replace("%","!%").replace("_","!_");
                    where += " AND " + col + " LIKE ? ESCAPE '!'"; args.add("%" + v + "%");
                } else {
                    String operator = switch(op) {case "eq" -> "="; case "ne" -> "<>"; case "gt" -> ">"; case "ge" -> ">="; case "lt" -> "<"; case "le" -> "<="; default -> throw new ApiException(400,"筛选操作无效");};
                    where += " AND " + col + operator + "?"; args.add(convert(c,f.get("value")));
                }
            }
        }
        String sort = query.getOrDefault("sort", defaultSort(t));
        visibleColumn(t,sort); String direction = query.getOrDefault("direction","desc");
        if (!Set.of("asc","desc").contains(direction)) throw new ApiException(400,"排序方向无效");
        int page = integer(query.getOrDefault("page","1"),1,1000000), size = integer(query.getOrDefault("size","20"),1,100);
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + q(name) + " d WHERE " + where,Long.class,args.toArray());
        args.add(size); args.add((page-1)*size);
        String order = "CASE WHEN d." + q(sort) + " IS NULL THEN 1 ELSE 0 END,d." + q(sort) + " " + direction;
        for (String key : t.keys) if (!key.equals(sort)) order += ",d." + q(key) + " " + direction;
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT " + select(t) + " FROM " + q(name) + " d WHERE " + where + " ORDER BY " + order + " LIMIT ? OFFSET ?",args.toArray());
        return Map.of("rows",rows.stream().map(r -> pack(t,r)).toList(),"total",count);
    }
    private String defaultSort(Table table) {
        String businessDate = switch (table.name) {
            case "oa_hr_employee", "oa_hr_employment_period" -> "entry_date";
            case "oa_hr_salary", "oa_hr_event", "oa_commission_rule" -> "effective_date";
            case "oa_hr_attendance_batch", "oa_hr_payroll", "oa_commission_batch" -> "period";
            case "oa_hr_attendance_row" -> "work_date";
            case "oa_finance_record" -> "business_date";
            case "oa_finance_receivable" -> "due_date";
            case "oa_finance_collection" -> "next_date";
            case "oa_crm_contract_receipt" -> "receipt_date";
            case "oa_customer_followup" -> "followup_time";
            case "oa_recruit_application" -> "submitted_date";
            default -> "";
        };
        for (String field : List.of(businessDate, "create_time", "login_time", "oper_time", "start_time", "update_time")) {
            if (table.columns.containsKey(field) && !hidden(table, table.columns.get(field))) return field;
        }
        return table.keys.isEmpty() ? table.columns.keySet().iterator().next() : table.keys.get(0);
    }
    private static int integer(String value, int min, int max) {
        try { int n = Integer.parseInt(value); if (n >= min && n <= max) return n; } catch (Exception ignored) {}
        throw new ApiException(400,"分页参数无效");
    }
    private Object scalar(Object value) {
        try {
            if (value instanceof Clob c) return c.getSubString(1, Math.toIntExact(c.length()));
            if (value instanceof Long || value instanceof java.math.BigInteger || value instanceof BigDecimal) return value.toString();
            if (value instanceof java.util.Date || value instanceof java.time.temporal.TemporalAccessor) return value.toString();
            return value;
        } catch (Exception e) { throw new ApiException(500,"字段读取失败"); }
    }
    private Object redact(Object value) {
        if (value instanceof Map<?,?> m) {
            Map<String,Object> r = new LinkedHashMap<>(); m.forEach((k,v) -> r.put(k.toString(),DataTableRegistry.sensitive(k.toString()) ? "[已隐藏]" : redact(v))); return r;
        }
        if (value instanceof List<?> l) return l.stream().map(this::redact).toList();
        if (value instanceof String s && (s.stripLeading().startsWith("{") || s.stripLeading().startsWith("["))) {
            try { return json.writeValueAsString(redact(json.readValue(s,Object.class))); } catch (Exception ignored) {}
        }
        return value;
    }
    private Map<String,Object> normalized(Map<String,Object> row, boolean mask) {
        Map<String,Object> result = new TreeMap<>(); row.forEach((k,v) -> result.put(k.toLowerCase(Locale.ROOT),mask ? redact(scalar(v)) : scalar(v))); return result;
    }
    private Map<String,Object> pack(Table t, Map<String,Object> row) {
        Map<String,Object> key = new LinkedHashMap<>(); t.keys.forEach(k -> key.put(k,scalar(row.get(k))));
        return Map.of("values",snapshot(t,row),"key",key,"version",hash(normalized(row,false)),"maintenanceBlock",maintenanceBlock(t,row));
    }
    private String maintenanceBlock(Table t, Map<String,Object> row) {
        if (t.name.equals("oa_crm_contract_receipt")) return "实际到账流水请通过财务与回款管理办理退款或到账冲销；整客户清理请使用系统 → 特殊功能";
        if (t.name.equals("oa_finance_record") && (!"draft".equals(Objects.toString(row.get("status"),"draft")) || row.get("receipt_id") != null
            || row.get("workflow_request_id") != null || row.get("confirm_time") != null || row.get("confirm_by") != null))
            return "仅未提交、未入账的财务草稿可直接维护；请到对应业务页面办理撤回、作废、退款或冲销，整客户清理使用系统 → 特殊功能";
        return "";
    }
    private void assertContext(Table t, Map<String,Object> row, Map<String,Object> body) {
        List<DataPageRegistry.Filter> filters = new ArrayList<>();
        String pageKey = Objects.toString(body.get("pageKey"),"");
        if (!pageKey.isBlank()) filters.addAll(page(pageKey,t).filters());
        String context = Objects.toString(body.get("relationContext"),"");
        if (!context.isBlank()) {
            var r = relatedScope(t,context); filters.addAll(r.filters);
            filters.add(new DataPageRegistry.Filter(r.column,"eq",List.of(r.value.toString())));
        }
        for (var f : filters) {
            Column c = visibleColumn(t,f.field());
            boolean match = f.values().stream().anyMatch(v -> Objects.equals(Objects.toString(scalar(row.get(c.name)),null),Objects.toString(scalar(convert(c,v)),null)));
            if ((f.op().equals("ne") && match) || (!f.op().equals("ne") && !match)) throw new ApiException(409,"数据超出当前页面或关联定位范围，请刷新后重试");
        }
    }
    private Map<String,Object> snapshot(Table t, Map<String,Object> row) {
        Map<String,Object> visible = new LinkedHashMap<>();
        row.forEach((key,value) -> { Column c = t.columns.get(key.toLowerCase(Locale.ROOT)); if (c != null && !hidden(t,c)) visible.put(key,value); });
        return normalized(visible,true);
    }
    private String stringify(Object object) {
        try { return json.writeValueAsString(object); } catch(Exception e) { throw new ApiException(400,"数据格式错误"); }
    }
    private String hash(Object object) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stringify(object).getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private Object convert(Column c, Object value) {
        if (value == null) { if (!c.nullable) throw new ApiException(400,c.label + "不能为空"); return null; }
        String s = value.toString();
        try {
            if (kind(c).equals("number")) {
                BigDecimal n = new BigDecimal(s);
                if (Set.of(Types.BIGINT,Types.INTEGER,Types.SMALLINT,Types.TINYINT).contains(c.type)) {
                    long l = n.longValueExact();
                    if (c.type == Types.INTEGER) return Math.toIntExact(l);
                    if (c.type == Types.SMALLINT && (l < Short.MIN_VALUE || l > Short.MAX_VALUE)) throw new ArithmeticException();
                    if (c.type == Types.TINYINT && (l < -128 || l > 255)) throw new ArithmeticException();
                    return l;
                }
                if (n.scale() > c.scale || n.precision() - n.scale() > c.size - c.scale) throw new ArithmeticException();
                return n;
            }
            if (kind(c).equals("date")) return java.sql.Date.valueOf(LocalDate.parse(s));
            if (kind(c).equals("datetime")) return Timestamp.valueOf(LocalDateTime.parse(s.replace(' ','T')));
            if (kind(c).equals("boolean")) {
                if (!Set.of("true","false","0","1").contains(s)) throw new IllegalArgumentException();
                return s.equals("true") || s.equals("1");
            }
            if (s.length() > Math.min(c.size,100000)) throw new IllegalArgumentException();
            if (!c.nullable && s.isBlank()) throw new IllegalArgumentException();
            return s;
        } catch (Exception e) { throw new ApiException(400,c.label + "的类型、长度或精度不正确"); }
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Map<String,Object> body,String key) {
        if (!(body.get(key) instanceof Map<?,?> m)) throw new ApiException(400,key + "格式错误");
        return (Map<String,Object>)m;
    }
    private String keyWhere(Table t, Map<String,Object> key, List<Object> args) {
        if (t.keys.isEmpty() || !key.keySet().equals(new HashSet<>(t.keys))) throw new ApiException(400,"主键不完整或数据表不支持维护");
        return t.keys.stream().map(k -> { args.add(convert(t.columns.get(k),key.get(k))); return "d." + q(k) + "=?"; }).collect(Collectors.joining(" AND "));
    }
    private Map<String,Object> current(Table t, Map<String,Object> body, boolean lock) {
        List<Object> args = new ArrayList<>(); String key = keyWhere(t,object(body,"key"),args);
        var rows = jdbc.queryForList("SELECT " + select(t) + " FROM " + q(t.name) + " d WHERE " + requiredScope(t) + " AND " + key + (lock ? " FOR UPDATE" : ""),args.toArray());
        if (rows.isEmpty()) throw new ApiException(404,"数据不存在或不属于当前企业");
        var row = rows.get(0);
        if (!Objects.equals(body.get("version"),hash(normalized(row,false)))) throw new ApiException(409,"数据已被修改，请刷新后重试");
        return row;
    }
    public List<Map<String,Object>> impact(String name,Map<String,Object> body) {
        Table t = table(name); var row = current(t,body,false); assertContext(t,row,body);
        String block = maintenanceBlock(t,row); if (!block.isEmpty()) throw new ApiException(409,block);
        return references(t,row);
    }
    private record ClearSelection(String where, List<Object> args) {}
    private ClearSelection clearSelection(Table t, Map<String,Object> body) {
        String where = requiredScope(t);
        List<Object> args = new ArrayList<>();
        String pageKey = Objects.toString(body.get("pageKey"), "");
        if (!pageKey.isBlank()) where += fixedFilters(t, page(pageKey,t).filters(), args);
        String relationContext = Objects.toString(body.get("relationContext"), "");
        if (!relationContext.isBlank()) {
            Related relation = relatedScope(t, relationContext);
            where += " AND d." + q(relation.column) + "=?";
            args.add(convert(t.columns.get(relation.column), relation.value));
            where += fixedFilters(t, relation.filters, args);
        }
        Object rawFilters = body.get("filters");
        if (rawFilters instanceof List<?> filters) {
            if (filters.size() > 8) throw new ApiException(400, "最多设置8个筛选条件");
            for (Object raw : filters) {
                if (!(raw instanceof Map<?,?> filter)) throw new ApiException(400, "筛选格式错误");
                Column column = visibleColumn(t, Objects.toString(filter.get("field"), ""));
                String col = "d." + q(column.name);
                String op = Objects.toString(filter.get("op"), "eq");
                if (op.equals("null") || op.equals("notnull")) {
                    where += " AND " + col + (op.equals("null") ? " IS NULL" : " IS NOT NULL");
                } else if (op.equals("contains")) {
                    if (!Set.of("string", "text").contains(kind(column))) throw new ApiException(400, "包含筛选仅支持文本字段");
                    String value = Objects.toString(filter.get("value"), "").replace("!", "!!").replace("%", "!%").replace("_", "!_");
                    where += " AND " + col + " LIKE ? ESCAPE '!'";
                    args.add("%" + value + "%");
                } else {
                    String operator = switch (op) { case "eq" -> "="; case "ne" -> "<>"; case "gt" -> ">"; case "ge" -> ">="; case "lt" -> "<"; case "le" -> "<="; default -> throw new ApiException(400, "筛选操作无效"); };
                    where += " AND " + col + operator + "?";
                    args.add(convert(column, filter.get("value")));
                }
            }
        }
        return new ClearSelection(where, args);
    }
    private List<Map<String,Object>> clearCandidates(Table t, Map<String,Object> body, boolean lock) {
        ClearSelection selection = clearSelection(t, body);
        List<Object> args = new ArrayList<>(selection.args());
        return jdbc.queryForList("SELECT " + select(t) + " FROM " + q(t.name) + " d WHERE " + selection.where()
                + " ORDER BY " + t.keys.stream().map(k -> "d." + q(k)).collect(Collectors.joining(","))
                + " LIMIT 5001" + (lock ? " FOR UPDATE" : ""), args.toArray());
    }
    private Map<String,Object> clearCheck(Table t, Map<String,Object> body, boolean lock) {
        if (!fullMaintenance() || !canDelete(t, true)) throw new ApiException(403, "整表清理仅限完整数据维护账号使用");
        if (t.name.equals("sys_data_table_history")) throw new ApiException(409, "数据表维护审计记录不可清理");
        requiredScope(t);
        List<Map<String,Object>> candidates = clearCandidates(t, body, lock);
        if (candidates.size() > 5000) throw new ApiException(409, "匹配记录超过5000条，请先增加筛选条件再清理");
        List<Map<String,Object>> blockers = new ArrayList<>();
        Map<String,Long> references = new TreeMap<>();
        for (Map<String,Object> row : candidates) {
            String block = maintenanceBlock(t, row);
            if (!block.isBlank()) blockers.add(Map.of("key", primaryKey(t,row), "reason", block));
            for (Map<String,Object> reference : references(t,row)) {
                String tableName = Objects.toString(reference.get("table"), "");
                references.merge(tableName, ((Number)reference.get("count")).longValue(), Long::sum);
            }
        }
        return Map.of("total", candidates.size(), "blocked", blockers.size() + references.values().stream().mapToLong(Long::longValue).sum(),
                "businessLocked", blockers.size(), "references", references, "examples", blockers.stream().limit(10).toList());
    }
    private Map<String,Object> primaryKey(Table t, Map<String,Object> row) {
        Map<String,Object> key = new LinkedHashMap<>();
        t.keys.forEach(field -> key.put(field, scalar(row.get(field))));
        return key;
    }
    public Map<String,Object> clearPreview(String name, Map<String,Object> body) {
        Table t = table(name);
        return clearCheck(t, body, false);
    }
    public Map<String,Object> clearRelatedRows(String sourceName, String targetName, Map<String,Object> body) {
        Table source = table(sourceName), target = table(targetName);
        Map<String,Object> parentPreview = clearCheck(source, body, false);
        if (!((Map<?,?>)parentPreview.get("references")).containsKey(target.name))
            throw new ApiException(409, "当前清理范围内没有该表的关联记录，请重新预览");
        List<Map<String,Object>> parents = clearCandidates(source, body, false);
        if (parents.size() > 5000) throw new ApiException(409, "匹配记录超过5000条，请先增加筛选条件");
        List<Map<String,Object>> result = new ArrayList<>();
        for (var relation : catalog().relations) {
            if (!relation.target().equals(source.name) || !relation.table().equals(target.name)) continue;
            List<Object> values = parents.stream().map(row -> row.get(relation.targetColumn())).filter(Objects::nonNull).distinct().toList();
            if (values.isEmpty()) continue;
            Column foreignKey = target.columns.get(relation.column());
            if (foreignKey == null) continue;
            List<Object> args = new ArrayList<>(values.stream().map(value -> convert(foreignKey, value)).toList());
            List<Map<String,Object>> rows = jdbc.queryForList("SELECT " + select(target) + " FROM " + q(target.name) + " d WHERE "
                    + requiredScope(target) + " AND d." + q(relation.column()) + " IN (" + String.join(",", Collections.nCopies(args.size(), "?")) + ") ORDER BY d." + target.keys.stream().map(DataTableService::q).collect(Collectors.joining(",")) + " LIMIT 5001", args.toArray());
            if (result.size() + rows.size() > 5000) throw new ApiException(409, "关联记录超过5000条，请先缩小当前表的筛选范围");
            for (Map<String,Object> row : rows) {
                Map<String,Object> packed = new LinkedHashMap<>(pack(target, row));
                packed.put("relationColumn", relation.column());
                result.add(packed);
            }
        }
        return Map.of("rows", result, "total", result.size(), "table", target.name);
    }
    @Transactional
    public void deleteClearRelated(String sourceName, String targetName, Map<String,Object> body) {
        Table source = table(sourceName), target = table(targetName);
        if (!fullMaintenance() || !canDelete(target, true)) throw new ApiException(403, "关联记录清理仅限完整数据维护账号使用");
        Map<String,Object> parentPreview = clearCheck(source, body, true);
        if (!((Map<?,?>)parentPreview.get("references")).containsKey(target.name))
            throw new ApiException(409, "当前清理范围内没有该表的关联记录，请重新预览");
        List<Map<String,Object>> parents = clearCandidates(source, body, true);
        if (parents.size() > 5000) throw new ApiException(409, "匹配记录超过5000条，请先增加筛选条件");
        var child = current(target, body, true);
        String column = Objects.toString(body.get("relationColumn"), "");
        boolean related = false;
        for (var relation : catalog().relations) {
            if (!relation.target().equals(source.name) || !relation.table().equals(target.name) || !relation.column().equals(column)) continue;
            related = parents.stream().anyMatch(parent -> Objects.equals(scalar(parent.get(relation.targetColumn())), scalar(child.get(relation.column()))));
            if (related) break;
        }
        if (!related) throw new ApiException(409, "该记录已不属于当前清理范围，请重新预览");
        delete(target.name, body);
    }
    private record CascadeRow(Table table, Map<String,Object> row) {}
    private static final class CascadePlan {
        final List<CascadeRow> deleteOrder = new ArrayList<>();
        final Map<String,Long> tables = new TreeMap<>();
        final List<Map<String,Object>> blocked = new ArrayList<>();
        final Set<String> visited = new HashSet<>();
        final Set<String> path = new HashSet<>();
    }
    private String rowIdentity(Table table, Map<String,Object> row) {
        return table.name + ":" + stringify(primaryKey(table,row));
    }
    private void collectCascade(Table table, Map<String,Object> row, CascadePlan plan, boolean lock) {
        collectCascade(table,row,plan,lock,false);
    }
    private void collectCascade(Table table, Map<String,Object> row, CascadePlan plan, boolean lock, boolean forceBusinessLocks) {
        if (plan.visited.size() >= 5000) {
            plan.blocked.add(Map.of("table",table.name,"key",primaryKey(table,row),"reason","级联记录总数超过5000条，请改用业务页面处理"));
            return;
        }
        String identity = rowIdentity(table,row);
        if (plan.path.contains(identity)) {
            plan.blocked.add(Map.of("table",table.name,"key",primaryKey(table,row),"reason","检测到循环关联，无法安全级联删除"));
            return;
        }
        if (!plan.visited.add(identity)) return;
        plan.path.add(identity);
        if (table.name.equals("sys_data_table_history") || DataTableRegistry.GLOBAL.contains(table.name) || !canDelete(table,true)) {
            plan.blocked.add(Map.of("table",table.name,"key",primaryKey(table,row),"reason","系统保护表、共享表或不可维护表不能级联删除"));
            plan.path.remove(identity);
            return;
        }
        for (var relation : catalog().relations) {
            if (!relation.target().equals(table.name) || row.get(relation.targetColumn()) == null) continue;
            Table child = catalog().tables.get(relation.table());
            if (child == null || !child.columns.containsKey(relation.column())) continue;
            if (child.keys.isEmpty() || !canDelete(child,true)) {
                plan.blocked.add(Map.of("table",child.name,"key",primaryKey(table,row),"reason","下游关联表不支持安全维护，不能级联删除"));
                continue;
            }
            List<Object> args = new ArrayList<>();
            String sql = "SELECT " + select(child) + " FROM " + q(child.name) + " d WHERE " + requiredScope(child)
                    + " AND d." + q(relation.column()) + "=? ORDER BY " + child.keys.stream().map(DataTableService::q).collect(Collectors.joining(","))
                    + " LIMIT 5001" + (lock ? " FOR UPDATE" : "");
            args.add(convert(child.columns.get(relation.column()),row.get(relation.targetColumn())));
            List<Map<String,Object>> descendants = jdbc.queryForList(sql,args.toArray());
            if (descendants.size() > 5000) {
                plan.blocked.add(Map.of("table",child.name,"key",primaryKey(table,row),"reason","单条记录的下游关联超过5000条，请改用业务页面处理"));
                continue;
            }
            for (Map<String,Object> descendant : descendants) collectCascade(child,descendant,plan,lock,forceBusinessLocks);
        }
        String financeEntity = switch (table.name) {
            case "oa_finance_record" -> "record";
            case "oa_finance_receivable" -> "receivable";
            case "oa_finance_collection" -> "collection";
            default -> "";
        };
        if (!financeEntity.isEmpty() && catalog().tables.containsKey("oa_finance_history")) {
            Table history = catalog().tables.get("oa_finance_history");
            List<Map<String,Object>> historyRows = jdbc.queryForList("SELECT " + select(history) + " FROM " + q(history.name) + " d WHERE " + requiredScope(history)
                    + " AND d.`entity_type`=? AND d.`entity_id`=?" + (lock ? " FOR UPDATE" : ""), financeEntity, row.get("id"));
            for (Map<String,Object> historyRow : historyRows) collectCascade(history,historyRow,plan,lock,forceBusinessLocks);
        }
        String block = forceBusinessLocks ? "" : maintenanceBlock(table,row);
        if (!block.isBlank()) plan.blocked.add(Map.of("table",table.name,"key",primaryKey(table,row),"reason",block));
        else {
            plan.tables.merge(table.name,1L,Long::sum);
            plan.deleteOrder.add(new CascadeRow(table,row));
        }
        plan.path.remove(identity);
    }
    private CascadePlan clearRelatedCascadePlan(String sourceName, String targetName, Map<String,Object> body, boolean lock) {
        Table source = table(sourceName), target = table(targetName);
        if (!fullMaintenance() || !canDelete(source,true) || !canDelete(target,true)) throw new ApiException(403,"关联级联清理仅限完整数据维护账号使用");
        Map<String,Object> parentPreview = clearCheck(source,body,lock);
        if (!((Map<?,?>)parentPreview.get("references")).containsKey(target.name)) throw new ApiException(409,"当前清理范围内没有该表的关联记录，请重新预览");
        List<Map<String,Object>> parents = clearCandidates(source,body,lock);
        if (parents.size() > 5000) throw new ApiException(409,"匹配记录超过5000条，请先增加筛选条件");
        CascadePlan plan = new CascadePlan();
        List<Map<String,Object>> requested = new ArrayList<>();
        Object rawRecords = body.get("records");
        if (rawRecords instanceof Collection<?> records) {
            if (records.isEmpty() || records.size() > 5000) throw new ApiException(400,"请选择1到5000条关联记录");
            for (Object raw : records) {
                if (!(raw instanceof Map<?,?> item)) throw new ApiException(400,"批量关联记录格式错误");
                Map<String,Object> record = new LinkedHashMap<>(); item.forEach((key,value) -> record.put(String.valueOf(key),value));
                requested.add(record);
            }
        } else requested.add(body);
        Set<String> selectedIdentities = new HashSet<>();
        for (Map<String,Object> record : requested) {
            Map<String,Object> selected = current(target,record,lock);
            String relationColumn = Objects.toString(record.get("relationColumn"),Objects.toString(body.get("relationColumn"),""));
            boolean related = catalog().relations.stream().anyMatch(relation -> relation.target().equals(source.name)
                    && relation.table().equals(target.name) && relation.column().equals(relationColumn)
                    && parents.stream().anyMatch(parent -> Objects.equals(scalar(parent.get(relation.targetColumn())),scalar(selected.get(relation.column())))));
            if (!related) throw new ApiException(409,"所选记录中有数据已不属于当前清理范围，请重新预览");
            if (selectedIdentities.add(rowIdentity(target,selected))) collectCascade(target,selected,plan,lock);
        }
        if (plan.deleteOrder.size() > 5000 && plan.blocked.isEmpty()) plan.blocked.add(Map.of("table",target.name,"key",primaryKey(target,plan.deleteOrder.get(0).row()),"reason","级联记录总数超过5000条，请改用业务页面处理"));
        return plan;
    }
    public Map<String,Object> previewClearRelatedCascade(String sourceName,String targetName,Map<String,Object> body) {
        CascadePlan plan=clearRelatedCascadePlan(sourceName,targetName,body,false);
        return Map.of("tables",plan.tables,"total",plan.deleteOrder.size(),"blocked",plan.blocked,"canDelete",plan.blocked.isEmpty());
    }
    @Transactional
    public int deleteClearRelatedCascade(String sourceName,String targetName,Map<String,Object> body) {
        CascadePlan plan=clearRelatedCascadePlan(sourceName,targetName,body,true);
        if(!plan.blocked.isEmpty()) throw new ApiException(409,"级联范围包含业务锁定、共享或受保护记录，请重新预览并按提示处理");
        String reason=optionalReason(body);
        for(CascadeRow item:plan.deleteOrder) {
            Map<String,Object> rowBody=new LinkedHashMap<>();
            rowBody.put("key",primaryKey(item.table(),item.row()));
            rowBody.put("version",hash(normalized(item.row(),false)));
            rowBody.put("reason",reason);
            delete(item.table().name,rowBody);
        }
        return plan.deleteOrder.size();
    }
    private CascadePlan clearCascadePlan(String name,Map<String,Object> body,boolean lock) {
        Table root=table(name);
        if(!fullMaintenance() || !canDelete(root,true)) throw new ApiException(403,"强制级联清理仅限完整数据维护账号使用");
        if(root.name.equals("sys_data_table_history")) throw new ApiException(409,"数据表维护审计记录不可清理");
        requiredScope(root);
        List<Map<String,Object>> roots=clearCandidates(root,body,lock);
        if(roots.size()>5000) throw new ApiException(409,"匹配记录超过5000条，请先增加筛选条件");
        CascadePlan plan=new CascadePlan();
        for(Map<String,Object> row:roots) collectCascade(root,row,plan,lock,true);
        return plan;
    }
    public Map<String,Object> previewClearCascade(String name,Map<String,Object> body) {
        CascadePlan plan=clearCascadePlan(name,body,false);
        List<Map<String,Object>> order=new ArrayList<>(); Set<String> seen=new LinkedHashSet<>();
        for(CascadeRow row:plan.deleteOrder) if(seen.add(row.table().name))
            order.add(Map.of("table",row.table().name,"label",DataTableRegistry.describe(row.table().name,"").label(),"count",plan.tables.get(row.table().name)));
        return Map.of("tables",plan.tables,"order",order,"total",plan.deleteOrder.size(),"blocked",plan.blocked,"canDelete",!plan.deleteOrder.isEmpty()&&plan.blocked.isEmpty());
    }
    @Transactional
    public int forceClearCascade(String name,Map<String,Object> body) {
        CascadePlan plan=clearCascadePlan(name,body,true);
        if(!plan.blocked.isEmpty()) throw new ApiException(409,"关联范围含系统保护、共享、越权或无法归属的记录，本次未删除");
        if(plan.deleteOrder.isEmpty()) return 0;
        String reason=optionalReason(body);
        for(CascadeRow item:plan.deleteOrder) {
            Table table=item.table(); Map<String,Object> row=item.row(); Map<String,Object> key=primaryKey(table,row);
            if (stableContractServiceType(row)) throw new ApiException(409,"已有合同或历史版本使用此分类，请先在字典中替换归类");
            List<Object> args=new ArrayList<>();
            String where=table.keys.stream().map(field -> {
                args.add(convert(table.columns.get(field),key.get(field)));
                return q(field)+"=?";
            }).collect(Collectors.joining(" AND "));
            jdbc.update("DELETE FROM "+q(table.name)+" WHERE "+where,args.toArray());
            audit(table,"删除",key,snapshot(table,row),null,reason);
        }
        return plan.deleteOrder.size();
    }
    @Transactional
    public int clear(String name, Map<String,Object> body) {
        Table t = table(name);
        String reason = optionalReason(body);
        Map<String,Object> check = clearCheck(t, body, true);
        if (((Number)check.get("blocked")).longValue() > 0L)
            throw new ApiException(409, "存在业务锁定记录或关联数据，已取消整批清理；请先在业务页面处理关联后重试");
        List<Map<String,Object>> candidates = clearCandidates(t, body, true);
        if (candidates.size() > 5000) throw new ApiException(409, "匹配记录超过5000条，请先增加筛选条件再清理");
        int deleted = 0;
        for (Map<String,Object> row : candidates) {
            Map<String,Object> packed = pack(t,row);
            Map<String,Object> deleteBody = new LinkedHashMap<>();
            deleteBody.putAll(body);
            deleteBody.put("key", packed.get("key"));
            deleteBody.put("version", packed.get("version"));
            deleteBody.put("reason", reason);
            delete(name, deleteBody);
            deleted++;
        }
        return deleted;
    }
    private List<Map<String,Object>> references(Table t, Map<String,Object> row) {
        List<Map<String,Object>> result = new ArrayList<>();
        for (var r : catalog().relations) if (r.target().equals(t.name) && row.get(r.targetColumn()) != null) {
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + q(r.table()) + " WHERE " + q(r.column()) + "=?",Long.class,row.get(r.targetColumn()));
            if (count > 0) result.add(Map.of("table",r.table(),"label",DataTableRegistry.describe(r.table(),"").label(),"column",r.column(),"count",count));
        }
        return result;
    }
    private void audit(Table t, String action, Map<String,Object> key, Object before, Object after, String reason) {
        var user = admin();
        jdbc.update("INSERT INTO sys_data_table_history(tenant_id,table_name,action,record_key,before_data,after_data,reason,operator_id,operator_name) VALUES(?,?,?,?,?,?,?,?,?)",
            user.tenantId(),t.name,action,stringify(key),before == null ? null : stringify(before),after == null ? null : stringify(after),reason,user.userId(),user.nickname() == null ? user.username() : user.nickname());
    }
    private String reason(Map<String,Object> body) {
        String r = Objects.toString(body.get("reason"),"").trim();
        if (r.isEmpty() || r.length() > 500) throw new ApiException(400,"请填写500字以内的操作原因");
        return r;
    }
    private String optionalReason(Map<String,Object> body) {
        String r = Objects.toString(body.get("reason"),"").trim();
        if (r.length() > 500) throw new ApiException(400,"操作原因不能超过500字");
        return r;
    }
    @Transactional
    public Map<String,Object> save(String name,Map<String,Object> body,boolean create) {
        Table t = table(name); requiredScope(t); String reason = reason(body); boolean full = fullMaintenance();
        Set<String> allowed = writable(t,create,full);
        if (t.keys.isEmpty() || allowed.isEmpty() || (create && !canCreate(t,full))) throw new ApiException(403,"此表不支持当前维护操作");
        Map<String,Object> before = create ? null : current(t,body,true);
        if (before != null) {
            assertContext(t,before,body);
            String block = maintenanceBlock(t,before); if (!block.isEmpty()) throw new ApiException(409,block);
        }
        Map<String,Object> input = object(body,"values"), values = new LinkedHashMap<>();
        if (input.isEmpty()) throw new ApiException(400,"没有提交修改内容");
        if (t.name.equals("sys_dict_type") && !create && BusinessDictionary.managed(Objects.toString(before.get("dict_type"),""))
                && input.containsKey("dict_type") && !Objects.equals(scalar(before.get("dict_type")),scalar(input.get("dict_type"))))
            throw new ApiException(400,"业务字典编码固定，只能修改字典名称或备注");
        if (t.name.equals("sys_dict_data")) {
            String type = Objects.toString(create ? input.get("dict_type") : before.get("dict_type"), "");
            if (create && BusinessDictionary.CONTRACT_SERVICE.equals(type)) {
                var option = new LinkedHashMap<String,Object>();
                option.put("dictType",type); option.put("dictValue",input.get("dict_value")); option.put("dictLabel",input.get("dict_label"));
                contractDictionary.validateNew(option);
                input.put("dict_value",option.get("dictValue")); input.put("dict_label",option.get("dictLabel"));
            }
            if (!create && BusinessDictionary.CONTRACT_SERVICE.equals(input.get("dict_type")) && !Objects.equals(type,input.get("dict_type")))
                throw new ApiException(400,"请在合同服务类型字典中新建分类，不能移动其他字典选项");
            if (!create && BusinessDictionary.managed(type)
                    && (input.containsKey("dict_type") && !Objects.equals(scalar(before.get("dict_type")),scalar(input.get("dict_type")))
                    || input.containsKey("dict_value") && !Objects.equals(scalar(before.get("dict_value")),scalar(input.get("dict_value")))))
                throw new ApiException(400,"业务字典编码固定，只能修改显示名称、顺序或启停状态");
        }
        for (var e : input.entrySet()) {
            if (!allowed.contains(e.getKey())) throw new ApiException(403,"字段不允许维护：" + e.getKey());
            if (!full && !create && Set.of("merchant_id","dict_type").contains(e.getKey()) && !Objects.equals(scalar(before.get(e.getKey())),scalar(convert(t.columns.get(e.getKey()),e.getValue()))))
                throw new ApiException(403,"不允许变更所属客户或字典编码");
            Object value = convert(t.columns.get(e.getKey()),e.getValue());
            if (name.equals("sys_user") && e.getKey().equals("password")) {
                if (value == null || value.toString().isBlank()) throw new ApiException(400,"登录密码不能为空");
                value = passwords.encode(value.toString());
            }
            values.put(e.getKey(),value);
        }
        if (create) {
            if (t.columns.containsKey("tenant_id")) values.put("tenant_id",admin().tenantId());
            for (String field : List.of("create_by","update_by")) if (t.columns.containsKey(field) && !values.containsKey(field))
                values.put(field,convert(t.columns.get(field),kind(t.columns.get(field)).equals("number") ? admin().userId() : admin().username()));
            for (Column c : t.columns.values()) if (!c.nullable && !c.auto && !c.generated && c.defaultValue == null && !values.containsKey(c.name)) throw new ApiException(400,"缺少必填字段：" + c.label);
        } else {
            values.entrySet().removeIf(e -> Objects.equals(scalar(before.get(e.getKey())),scalar(e.getValue())));
            if (values.isEmpty()) throw new ApiException(400,"数据未发生变化");
            if (t.columns.containsKey("revision") && !values.containsKey("revision")) values.put("revision",((Number)before.get("revision")).longValue()+1);
            if (t.columns.containsKey("update_time") && !values.containsKey("update_time")) values.put("update_time",Timestamp.valueOf(LocalDateTime.now()));
            if (t.columns.containsKey("update_by") && !values.containsKey("update_by")) {
                Column c = t.columns.get("update_by"); values.put("update_by",convert(c,kind(c).equals("number") ? admin().userId() : admin().username()));
            }
        }
        Map<String,Object> merged = new LinkedHashMap<>(); if (before != null) merged.putAll(before); merged.putAll(values);
        assertContext(t,merged,body);
        String block = maintenanceBlock(t,merged); if (!block.isEmpty()) throw new ApiException(409,block);
        validate(t,merged,create,full);
        Map<String,Object> key = new LinkedHashMap<>();
        if (create) {
            var holder = new GeneratedKeyHolder();
            String sql = "INSERT INTO " + q(name) + " (" + values.keySet().stream().map(DataTableService::q).collect(Collectors.joining(",")) + ") VALUES (" + String.join(",",Collections.nCopies(values.size(),"?")) + ")";
            jdbc.update(connection -> { var ps = connection.prepareStatement(sql,t.keys.toArray(String[]::new)); int i=1; for (Object v : values.values()) ps.setObject(i++,v); return ps; },holder);
            for (String field : t.keys) {
                Object value = values.get(field);
                if (value == null) value = JdbcGeneratedKeys.value(holder, field);
                if (value == null) throw new ApiException(400,"无法取得新增记录主键：" + field);
                key.put(field,value);
            }
        } else {
            key.putAll(object(body,"key")); List<Object> args = new ArrayList<>(values.values()); String keySql = keyWhere(t,key,args);
            jdbc.update("UPDATE " + q(name) + " d SET " + values.keySet().stream().map(k -> q(k)+"=?").collect(Collectors.joining(",")) + " WHERE " + requiredScope(t) + " AND " + keySql,args.toArray());
        }
        List<Object> args = new ArrayList<>(); String keySql = keyWhere(t,key,args);
        var saved = jdbc.queryForList("SELECT " + select(t) + " FROM " + q(name) + " d WHERE " + requiredScope(t) + " AND " + keySql,args.toArray());
        if (saved.isEmpty()) throw new ApiException(400,"保存后数据超出当前企业范围，已撤销本次操作");
        var after = saved.get(0);
        Map<String,Object> auditBefore = before == null ? null : snapshot(t,before), auditAfter = snapshot(t,after);
        for (String field : input.keySet()) if (hidden(t,t.columns.get(field))) {
            if (auditBefore != null) auditBefore.put(field,"[已隐藏]");
            auditAfter.put(field,"[已更新]");
        }
        audit(t,create ? "新增" : "修改",normalized(key,true),auditBefore,auditAfter,reason);
        return pack(t,after);
    }
    private void validate(Table t, Map<String,Object> row, boolean create, boolean full) {
        for (var r : catalog().relations) if (r.table().equals(t.name) && row.get(r.column()) != null) {
            Table parent = catalog().tables.get(r.target()); String scope = requiredScope(parent);
            var parents = jdbc.queryForList("SELECT d." + q(r.targetColumn()) + " FROM " + q(r.target()) + " d WHERE " + scope + " AND d." + q(r.targetColumn()) + "=? FOR UPDATE",row.get(r.column()));
            if (parents.isEmpty()) throw new ApiException(400,"关联数据不存在或不属于当前企业：" + r.column());
        }
        if (full) return;
        if (t.name.equals("oa_merchant_contact") && "1".equals(Objects.toString(row.get("primary_contact"),""))) {
            // Updating other rows implicitly would omit their individual before/after audit. Require an explicit edit instead.
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant_contact WHERE merchant_id=? AND primary_contact=1" + (create ? "" : " AND id<>?"),Long.class,
                create ? new Object[]{row.get("merchant_id")} : new Object[]{row.get("merchant_id"),row.get("id")});
            if (count > 0) throw new ApiException(400,"该客户已有主要联系人，请先将原联系人设为非主要联系人");
        }
        for (String field : switch(t.name) {case "oa_merchant" -> List.of("name","tax_number"); case "oa_recruit_talent" -> List.of("phone"); default -> List.<String>of();}) {
            Object value = row.get(field); if (value == null || value.toString().isBlank()) continue;
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + q(t.name) + " d WHERE " + requiredScope(t) + " AND " + q(field) + "=? AND id<>?",Long.class,value,row.get("id"));
            if (count > 0) throw new ApiException(400,DataTableRegistry.fieldLabel(field,"") + "已存在");
        }
        for (String field : List.of("primary_contact","experience_years","expected_salary","dict_sort"))
            if (row.get(field) != null && new BigDecimal(row.get(field).toString()).signum() < 0) throw new ApiException(400,field+"不能为负数");
        if (t.columns.containsKey("primary_contact") && row.get("primary_contact") != null && !Set.of("0","1").contains(row.get("primary_contact").toString())) throw new ApiException(400,"主要联系人仅允许0或1");
        if (DataTableRegistry.CRUD.contains(t.name) && t.columns.containsKey("status") && row.get("status") != null && !Set.of("0","1").contains(row.get("status").toString())) throw new ApiException(400,"状态仅允许0或1");
        if (t.name.equals("sys_dict_data")) {
            if (row.get("is_default") != null && !Set.of("Y","N").contains(row.get("is_default").toString())) throw new ApiException(400,"默认选项仅允许Y或N");
            List<Object> args = new ArrayList<>(Arrays.asList(row.get("dict_type"),row.get("dict_value")));
            String sql = "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type=? AND dict_value=?";
            if (!create) { sql += " AND dict_code<>?"; args.add(row.get("dict_code")); }
            if (jdbc.queryForObject(sql,Long.class,args.toArray()) > 0) throw new ApiException(400,"同一字典下的选项值不能重复");
        }
    }
    @Transactional
    public void delete(String name,Map<String,Object> body) {
        Table t = table(name); String reason = optionalReason(body);
        if (!canDelete(t,fullMaintenance())) throw new ApiException(403,"此表不支持当前删除操作");
        var before = current(t,body,true);
        assertContext(t,before,body);
        if ("sys_dict_type".equals(name) && BusinessDictionary.managed(Objects.toString(before.get("dict_type"),"")))
            throw new ApiException(409,"业务字典为系统维护类型，不能删除");
        if ("sys_dict_data".equals(name) && BusinessDictionary.managed(Objects.toString(before.get("dict_type"),"")))
            BusinessDictionary.requireDeletable(jdbc,Objects.toString(before.get("dict_type"),""),before.get("dict_value"));
        if (stableContractServiceType(before)) throw new ApiException(409,"已有合同或历史版本使用此分类，请先在字典中替换归类");
        String block = maintenanceBlock(t,before); if (!block.isEmpty()) throw new ApiException(409,block);
        if (!references(t,before).isEmpty()) throw new ApiException(409,"存在关联数据，不能直接删除，请先在业务页面处理关联");
        if (name.equals("oa_finance_record")) {
            // A pristine draft has no posting/approval side effects. Archive its exclusively owned
            // polymorphic history in maintenance audit before deleting it, in this same transaction.
            Table history = table("oa_finance_history");
            var children = jdbc.queryForList("SELECT " + select(history) + " FROM oa_finance_history d WHERE " + requiredScope(history) + " AND entity_type='record' AND entity_id=? FOR UPDATE",before.get("id"));
            for (var child : children) {
                audit(history,"删除",Map.of("id",scalar(child.get("id"))),snapshot(history,child),null,reason);
                jdbc.update("DELETE FROM oa_finance_history WHERE id=?",child.get("id"));
            }
        }
        Map<String,Object> key = object(body,"key");
        if (t.keys.isEmpty() || !key.keySet().equals(new HashSet<>(t.keys))) throw new ApiException(400,"主键不完整或数据表不支持维护");
        List<Object> args = new ArrayList<>();
        String keyWhere = t.keys.stream().map(field -> {
            args.add(convert(t.columns.get(field), key.get(field)));
            return q(field) + "=?";
        }).collect(Collectors.joining(" AND "));
        jdbc.update("DELETE FROM " + q(name) + " WHERE " + keyWhere,args.toArray());
        audit(t,"删除",key,snapshot(t,before),null,reason);
    }
    private boolean stableContractServiceType(Map<String,Object> row) {
        return row != null && ContractServiceType.DICT_TYPE.equals(row.get("dict_type"))
                && BusinessDictionary.contractReferences(jdbc,row.get("dict_value"))>0;
    }
    public Map<String,Object> history(String name,int page,int size) {
        table(name); var tenant = admin().tenantId(); page = integer(""+page,1,1000000); size = integer(""+size,1,100);
        var rows = jdbc.queryForList("SELECT * FROM sys_data_table_history WHERE tenant_id=? AND table_name=? ORDER BY id DESC LIMIT ? OFFSET ?",tenant,name,size,(page-1)*size);
        return Map.of("rows",rows.stream().map(r -> normalized(r,true)).toList(),"total",jdbc.queryForObject("SELECT COUNT(*) FROM sys_data_table_history WHERE tenant_id=? AND table_name=?",Long.class,tenant,name));
    }
}
