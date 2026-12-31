package com.seal.oa.system;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.zip.*;

/** Fixed-admin test-data maintenance. All targets come from the business registry and tenant-scoped metadata. */
@Service
public class BusinessCleanupService {
    private final JdbcTemplate jdbc;private final DataTableService data;private final SystemService system;private final ObjectMapper json;
    private final CustomerCleanupGate gate;private final TransactionTemplate tx;private final Path backups;
    private final Map<Long,CatalogCache> catalogCache=new ConcurrentHashMap<>();
    private final ThreadLocal<SystemService.UserAccount> requestAdmin=new ThreadLocal<>();
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.oa.CrmContractService> contracts;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<com.seal.oa.recruitment.RecruitmentService> recruitment;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<ProjectDeletionService> projectDeletion;
    private static final int LIMIT=5000;
    private record CatalogCache(long created,List<Map<String,Object>> pages){}
    public BusinessCleanupService(JdbcTemplate jdbc,DataTableService data,SystemService system,ObjectMapper json,CustomerCleanupGate gate,PlatformTransactionManager manager,@Value("${app.business-cleanup-backup-dir:./data/business-cleanup-backups}")String backups){
        this.jdbc=jdbc;this.data=data;this.system=system;this.json=json;this.gate=gate;this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);this.backups=Path.of(backups).toAbsolutePath().normalize();
    }
    private SystemService.UserAccount admin(){var cached=requestAdmin.get();if(cached!=null)return cached;var u=system.requireCurrentUser();if(!system.isSuperAdminIdentity(u.userId()))throw new ApiException(403,"业务数据清理仅限固定超级管理员使用");return u;}
    private long tenant(){return admin().tenantId();}
    private <T>T raw(Supplier<T> work){
        var previous=requestAdmin.get();var u=previous!=null?previous:loadAdmin();requestAdmin.set(u);
        try{return BusinessCleanupScope.raw(work);}finally{if(previous==null)requestAdmin.remove();else requestAdmin.set(previous);}
    }
    private SystemService.UserAccount loadAdmin(){var u=system.requireCurrentUser();if(!system.isSuperAdminIdentity(u.userId()))throw new ApiException(403,"业务数据清理仅限固定超级管理员使用");return u;}
    private String s(Object v){return v==null?"":v.toString();}
    private String json(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new ApiException(400,"清理数据格式错误");}}
    private String hash(Object value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json(value).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private Map<String,Object> object(Object value){if(!(value instanceof Map<?,?> m))throw new ApiException(400,"清理参数格式错误");var out=new LinkedHashMap<String,Object>();m.forEach((k,v)->out.put(k.toString(),v));return out;}
    private String identity(String table,Map<String,Object> row){return table+":"+s(row.get(BusinessCleanupSql.key(table)));}
    private boolean deleted(String table,Object id){return jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_deleted_record WHERE table_name=? AND record_id=? AND tenant_id=?",Integer.class,table,s(id),tenant())>0||BusinessRecordRegistry.TABLES.contains(table)&&jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_record_archive WHERE table_name=? AND record_id=? AND tenant_id=?",Integer.class,table,s(id),tenant())>0;}
    private boolean matches(BusinessCleanupRegistry.Page page,Map<String,Object> row){
        for(var f:page.filters()){boolean hit=f.values().contains(s(row.get(f.field())));if(f.op().equals("ne")?hit:!hit)return false;}
        if(page.table().equals("oa_hr_employee")){long user=Long.parseLong(s(row.get("user_id")));if(user==1||system.isSuperAdminIdentity(user))return false;}
        return true;
    }
    private List<Map<String,Object>> pageRows(BusinessCleanupRegistry.Page page,Map<String,String> query){
        String state=query.getOrDefault("state","normal"),keyword=query.getOrDefault("keyword","").trim().toLowerCase(Locale.ROOT);
        if(!Set.of("normal","deleted","all").contains(state))throw new ApiException(400,"数据状态无效");
        var all=data.cleanupQueryRows(page.table(),page.filters(),state,keyword);if(all.size()>LIMIT)throw new ApiException(409,"匹配数据超过5000条，请输入关键词缩小范围后分批清理");
        return all.stream().filter(r->matches(page,r))
            .sorted(Comparator.comparing((Map<String,Object> r)->s(r.getOrDefault("create_time",r.getOrDefault("id",r.get("user_id"))))).reversed()).toList();
    }
    private Map<String,Object> enrich(String table,Map<String,Object> row){
        var out=new LinkedHashMap<>(row);
        if(table.equals("biz_record")){var payload=payload(row.get("payload_json"));out.put("business_name",payload.get("name"));out.put("business_code",payload.get("code"));out.put("customer_name",payload.getOrDefault("customerName",payload.get("merchantName")));}
        for(var ref:new String[][]{{"customer_id","oa_merchant","id","name","customer_name"},{"merchant_id","oa_merchant","id","name","customer_name"},{"contract_id","oa_crm_contract","id","name","contract_name"},{"project_id","oa_delivery_project","id","name","project_name"},{"user_id","sys_user","user_id","nick_name","employee_name"},{"user_id","sys_user","user_id","phonenumber","employee_phone"},{"talent_id","oa_recruit_talent","id","name","talent_name"},{"job_id","oa_recruit_job","id","title","job_title"}}){
            if(row.get(ref[0])!=null){var found=jdbc.queryForList("SELECT `"+ref[3]+"` AS label FROM `"+ref[1]+"` WHERE `"+ref[2]+"`=?",row.get(ref[0]));if(!found.isEmpty())out.put(ref[4],found.get(0).get("label"));}
        }return out;
    }
    public void invalidateCatalog(long tenant){catalogCache.remove(tenant);}
    public List<Map<String,Object>> catalog(){return raw(()->{
        var user=admin();long tenant=user.tenantId();var cached=catalogCache.get(tenant);if(cached!=null&&System.currentTimeMillis()-cached.created()<15000)return cached.pages();
        var registered=data.pages();var out=new ArrayList<Map<String,Object>>();var existing=data.cleanupExistingTables();
        for(var p:BusinessCleanupRegistry.PAGES.values())if(existing.contains(p.table())){
            var item=new LinkedHashMap<String,Object>();item.put("key",p.key());item.put("group",p.group());item.put("title",p.title());item.put("table",p.table());item.put("summary",p.summary());
            for(var r:registered)if(p.key().equals(r.get("key"))){item.put("currentTitle",r.getOrDefault("currentTitle",p.title()));item.put("route",r.getOrDefault("route",""));item.put("sources",r.get("sources"));}
            if(!item.containsKey("currentTitle")){var names=jdbc.queryForList("SELECT module_name FROM sys_module WHERE tenant_id=? AND component=? AND status='0' ORDER BY hidden,module_id",admin().tenantId(),p.component());if(!names.isEmpty()&&!p.title().contains(" / "))item.put("currentTitle",p.group()+" / "+names.get(0).get("module_name"));}
            if(!p.summary()){var counts=data.cleanupCounts(p.table(),p.filters(),tenant);item.put("count",counts.normal());item.put("deletedCount",counts.deleted());}
            out.add(item);
        }var result=List.copyOf(out);catalogCache.put(tenant,new CatalogCache(System.currentTimeMillis(),result));return result;
    });}
    public Map<String,Object> rows(String key,Map<String,String> q){return raw(()->{
        var page=BusinessCleanupRegistry.page(key);if(page.summary())return Map.of("rows",List.of(),"total",0,"summary",true);
        var rows=pageRows(page,q);int number=positive(q.getOrDefault("page","1"),1,100000),size=positive(q.getOrDefault("size","20"),1,100);int from=Math.min(rows.size(),(number-1)*size),to=Math.min(rows.size(),from+size);
        var visible=rows.subList(from,to).stream().map(r->enrich(page.table(),r)).toList();var packed=visible.stream().map(r->pack(page.table(),r)).toList();
        return Map.of("rows",packed,"total",rows.size(),"table",page.table(),"columns",columns(page.table(),visible));
    });}
    private int positive(String value,int min,int max){try{int n=Integer.parseInt(value);if(n>=min&&n<=max)return n;}catch(Exception ignored){}throw new ApiException(400,"分页参数无效");}
    private List<Map<String,String>> columns(String table,List<Map<String,Object>> rows){
        var common=List.of("id","user_id","name","title","code","serial","business_name","business_code","employee_no","employee_name","employee_phone","customer_name","contract_name","project_name","talent_name","job_title","phone","period","service_month","work_date","amount","gross_amount","net_amount","status","stage","create_time");
        var keys=data.cleanupTable(table).columns();return common.stream().filter(k->keys.contains(k)||rows.stream().anyMatch(r->r.containsKey(k))).map(k->Map.of("key",k,"label",switch(k){case "business_name"->"商机名称";case "business_code"->"商机编号";case "employee_name"->"员工姓名";case "employee_phone"->"手机号";case "customer_name"->"客户";case "contract_name"->"合同";case "project_name"->"项目";case "talent_name"->"候选人";case "job_title"->"职位";default->DataTableRegistry.fieldLabel(k,"");})).toList();
    }
    private Map<String,Object> pack(String table,Map<String,Object> row){
        var base=rawRow(row);
        var view=new LinkedHashMap<>(data.cleanupSnapshot(table,row));for(String field:List.of("business_name","business_code","customer_name","contract_name","project_name","employee_name","employee_phone","talent_name","job_title"))if(row.containsKey(field))view.put(field,row.get(field));
        return Map.of("id",s(row.get(BusinessCleanupSql.key(table))),"values",view,"version",version(table,base),"deleted",deleted(table,row.get(BusinessCleanupSql.key(table))));
    }
    private Map<String,Object> rawRow(Map<String,Object> row){var base=new LinkedHashMap<>(row);for(String field:List.of("business_name","business_code","customer_name","contract_name","project_name","employee_name","employee_phone","talent_name","job_title"))base.remove(field);return base;}
    private String version(String table,Map<String,Object> row){return hash(data.cleanupSnapshot(table,rawRow(row)));}
    private record Row(String table,Map<String,Object> values){}
    private Map<String,Object> payload(Object value){try{return json.readValue(s(value),new TypeReference<Map<String,Object>>(){});}catch(Exception e){return Map.of();}}
    private static final class Plan {final LinkedHashMap<String,Row> rows=new LinkedHashMap<>();final List<Row> order=new ArrayList<>();final Set<String> path=new HashSet<>();final List<String> blocks=new ArrayList<>();final List<Row> roots=new ArrayList<>();boolean cycle;}
    private Plan plan(String key,Map<String,Object> body,boolean lock){
        var page=BusinessCleanupRegistry.page(key);if(page.summary())throw new ApiException(400,"汇总页面请先选择具体数据来源");var plan=new Plan();
        List<?> selected;
        if(Boolean.TRUE.equals(body.get("allFiltered"))){var filter=object(body.getOrDefault("query",Map.of()));var q=new HashMap<String,String>();for(String field:List.of("keyword","state"))if(filter.containsKey(field))q.put(field,s(filter.get(field)));selected=pageRows(page,q).stream().map(r->pack(page.table(),r)).toList();}
        else selected=body.get("records") instanceof List<?> r?r:List.of();
        if(selected.isEmpty()||selected.size()>LIMIT)throw new ApiException(400,"请选择1至5000条业务记录");
        for(var value:selected){var chosen=object(value);var found=data.cleanupRows(page.table(),BusinessCleanupSql.key(page.table()),chosen.get("id"),lock,tenant());var row=found.isEmpty()?null:found.get(0);if(row==null||!matches(page,row))throw new ApiException(409,"记录已变化或不属于当前列表，请刷新");
            if(!Objects.equals(s(chosen.get("version")),version(page.table(),row)))throw new ApiException(409,"记录已更新，请重新预览");
            if(plan.roots.stream().noneMatch(r->identity(r.table,r.values).equals(identity(page.table(),row))))plan.roots.add(new Row(page.table(),row));collect(page.table(),row,plan,lock);
        }
        // Jobs are owned by their unique project link, while candidates and user accounts remain shared.
        boolean expanded;do{int before=plan.rows.size();for(var row:new ArrayList<>(plan.rows.values()))if(row.table.equals("oa_delivery_project_job")&&row.values.get("job_id")!=null)children("oa_recruit_job","id",row.values.get("job_id"),plan,lock);expanded=plan.rows.size()!=before;}while(expanded);
        sortDeletionOrder(plan);return plan;
    }
    private void sortDeletionOrder(Plan plan){
        var outgoing=new HashMap<String,Set<String>>();var incoming=new HashMap<String,Integer>();for(String id:plan.rows.keySet()){outgoing.put(id,new LinkedHashSet<>());incoming.put(id,0);}
        for(var rel:data.cleanupRelations()){
            var parents=new HashMap<String,List<String>>();for(var entry:plan.rows.entrySet())if(entry.getValue().table.equals(rel.target())&&entry.getValue().values.get(rel.targetColumn())!=null)parents.computeIfAbsent(s(entry.getValue().values.get(rel.targetColumn())),v->new ArrayList<>()).add(entry.getKey());
            if(parents.isEmpty())continue;
            for(var entry:plan.rows.entrySet())if(entry.getValue().table.equals(rel.table())&&entry.getValue().values.get(rel.column())!=null)for(String parent:parents.getOrDefault(s(entry.getValue().values.get(rel.column())),List.of()))if(!parent.equals(entry.getKey())&&outgoing.get(entry.getKey()).add(parent))incoming.compute(parent,(k,v)->v+1);
        }
        var queue=new ArrayDeque<String>();for(String key:plan.rows.keySet())if(incoming.get(key)==0)queue.add(key);var order=new ArrayList<Row>();
        while(!queue.isEmpty()){String key=queue.remove();order.add(plan.rows.get(key));for(String parent:outgoing.get(key))if(incoming.compute(parent,(k,v)->v-1)==0)queue.add(parent);}
        plan.cycle=order.size()!=plan.rows.size();if(!plan.cycle){plan.order.clear();plan.order.addAll(order);}
    }
    private void collect(String table,Map<String,Object> row,Plan plan,boolean lock){
        String id=identity(table,row);if(plan.path.contains(id)){plan.cycle=true;return;}if(plan.rows.containsKey(id))return;
        if(plan.rows.size()>=LIMIT)throw new ApiException(409,"关联清理范围超过5000条，请缩小范围");
        if(!BusinessCleanupSql.TABLES.contains(table)){plan.blocks.add("关联到受保护数据："+table);return;}
        plan.path.add(id);plan.rows.put(id,new Row(table,row));
        for(var rel:data.cleanupRelations())if(rel.target().equals(table)&&row.get(rel.targetColumn())!=null){
            if(!BusinessCleanupSql.TABLES.contains(rel.table()))continue;
            for(var child:data.cleanupRows(rel.table(),rel.column(),row.get(rel.targetColumn()),lock,tenant()))collect(rel.table(),child,plan,lock);
        }
        // Employee files are not accounts; only explicitly employee-owned business records follow them.
        if(table.equals("oa_hr_employee"))for(String child:List.of("oa_hr_salary","oa_hr_employment_period","oa_hr_event","oa_hr_attendance_row","oa_hr_payroll_item","oa_hr_handover","oa_project_employee","oa_commission_line"))
            children(child,"user_id",row.get("user_id"),plan,lock);
        if(table.equals("oa_finance_record"))for(String field:List.of("receipt_id"))if(row.get(field)!=null)children("oa_crm_contract_receipt","id",row.get(field),plan,lock);
        if(table.equals("oa_commission_line")&&row.get("payroll_item_id")!=null)children("oa_hr_payroll_item","id",row.get("payroll_item_id"),plan,lock);
        for(String field:List.of("workflow_request_id","service_workflow_request_id"))if(row.get(field)!=null)children("oa_workflow_request","id",row.get(field),plan,lock);
        if(table.equals("oa_workflow_request")){
            if(row.get("process_instance_id")!=null)children("oa_process_instance","id",row.get("process_instance_id"),plan,lock);
            childrenFiltered("oa_todo","business_id",row.get("id"),"business_type",Set.of("workflowAction"),plan,lock);
        }
        if(table.equals("oa_process_instance")){children("oa_process_task","instance_id",row.get("id"),plan,lock);children("oa_todo","process_instance_id",row.get("id"),plan,lock);}
        String entity=switch(table){case "oa_recruit_job"->"job";case "oa_recruit_talent"->"talent";case "oa_recruit_application"->"application";default->"";};
        if(!entity.isEmpty()){childrenFiltered("oa_recruit_event","entity_id",row.get("id"),"entity_type",Set.of(entity),plan,lock);childrenFiltered("oa_recruit_approval","entity_id",row.get("id"),"entity_type",Set.of(entity),plan,lock);}
        String finance=switch(table){case "oa_finance_record"->"record";case "oa_finance_receivable"->"receivable";case "oa_finance_collection"->"collection";case "oa_crm_contract_monthly_settlement"->"monthlyStatement";default->"";};
        if(!finance.isEmpty())childrenFiltered("oa_finance_history","entity_id",row.get("id"),"entity_type",Set.of(finance),plan,lock);
        String type=switch(table){case "oa_delivery_project"->"deliveryProjectFollowup";case "oa_project_payroll_source"->"projectPayrollSource";default->"";};
        if(!type.isEmpty())childrenFiltered("oa_todo","business_id",row.get("id"),"business_type",Set.of(type),plan,lock);
        // Free-form billing term keys are a real relation, not a numeric ID coincidence.
        if(table.equals("oa_crm_contract_monthly_settlement")&&row.get("term_key")!=null){for(String child:List.of("oa_finance_record","oa_crm_contract_receipt","oa_finance_collection"))for(var c:data.cleanupRows(child,"contract_id",row.get("contract_id"),lock,tenant()))if(s(c.get("term_key")).equals(s(row.get("term_key"))))collect(child,c,plan,lock);}
        plan.order.add(new Row(table,row));plan.path.remove(id);
    }
    private void children(String table,String column,Object value,Plan plan,boolean lock){if(value!=null&&data.cleanupExistingTables().contains(table))for(var child:data.cleanupRows(table,column,value,lock,tenant()))collect(table,child,plan,lock);}
    private void childrenFiltered(String table,String column,Object value,String filter,Set<String> values,Plan plan,boolean lock){if(value!=null&&data.cleanupExistingTables().contains(table))for(var child:data.cleanupRows(table,column,value,lock,tenant()))if(values.contains(s(child.get(filter))))collect(table,child,plan,lock);}
    private boolean independent(Row root,Plan plan){
        Set<String> owned=switch(root.table){case "oa_merchant"->Set.of("oa_merchant_contact","oa_merchant_account","oa_merchant_collaborator","oa_customer_followup");case "oa_crm_contract"->Set.of("oa_crm_contract_version","oa_crm_contract_history","oa_crm_contract_reminder_log");case "oa_recruit_talent"->Set.of("oa_recruit_resume","oa_recruit_event");case "oa_recruit_job"->Set.of("oa_recruit_version","oa_recruit_event");case "oa_finance_record","oa_finance_collection","oa_finance_receivable"->Set.of("oa_finance_history");case "oa_hr_attendance_batch"->Set.of("oa_hr_attendance_row");case "oa_project_cost_estimate"->Set.of();default->Set.of();};
        return !plan.cycle&&plan.blocks.isEmpty()&&plan.rows.values().stream().allMatch(r->identity(r.table,r.values).equals(identity(root.table,root.values))||owned.contains(r.table))&&plan.rows.values().stream().noneMatch(r->deleted(r.table,r.values.get(BusinessCleanupSql.key(r.table))));
    }
    private String signature(Plan plan){return hash(plan.rows.values().stream().map(r->List.of(r.table,data.cleanupSnapshot(r.table,r.values),deleted(r.table,r.values.get(BusinessCleanupSql.key(r.table))))).toList());}
    private Map<String,Object> summary(Plan plan){
        var counts=new LinkedHashMap<String,Integer>();for(var row:plan.order)counts.merge(row.table,1,Integer::sum);
        var tables=counts.entrySet().stream().map(e->Map.of("table",e.getKey(),"label",DataTableRegistry.describe(e.getKey(),"").label(),"count",e.getValue())).toList();
        long physical=plan.roots.stream().filter(r->{var single=new Plan();collect(r.table,r.values,single,false);return independent(r,single);}).count();
        return Map.of("signature",signature(plan),"rootCount",plan.roots.size(),"total",plan.rows.size(),"physicalCount",physical,"softCount",plan.roots.size()-physical,"tables",tables,"blocks",plan.blocks,"canCascade",!plan.cycle&&plan.blocks.isEmpty(),"cycle",plan.cycle,
            "note","软删除保留原数据及唯一标识，关联明细一并退出业务查询与统计；恢复按整次清理范围执行。已发放工资、共享提成请核对预览范围。");
    }
    public Map<String,Object> preview(String key,Map<String,Object> body){return raw(()->summary(plan(key,body,false)));}
    public Map<String,Object> execute(String key,Map<String,Object> body){return raw(()->gate.exclusive(()->tx.execute(status->{
        var plan=plan(key,body,true);if(!signature(plan).equals(s(body.get("signature"))))throw new ApiException(409,"关联数据已变化，请重新预览后确认");
        if(!plan.blocks.isEmpty())throw new ApiException(409,"关联范围包含无法清理的数据，本次未执行");
        String mode=s(body.getOrDefault("mode","auto"));if(!Set.of("auto","cascade").contains(mode))throw new ApiException(400,"请选择清理方式");
        if(mode.equals("cascade")&&plan.cycle)throw new ApiException(409,"存在循环关联，请改用软删除保留关系");
        String operation=UUID.randomUUID().toString();var page=BusinessCleanupRegistry.page(key);var user=admin();
        var backup=Map.of("rows",plan.order.stream().map(r->Map.of("table",r.table,"row",r.values)).toList(),"page",key,"operator",user.username());
        String filename=operation+".zip";writeBackup(filename,backup);
        jdbc.update("INSERT INTO sys_business_cleanup_history(id,tenant_id,page_key,page_title,operation,operator_id,operator_name,result_json,backup_name) VALUES(?,?,?,?,?,?,?,?,?)",operation,user.tenantId(),key,page.group()+" / "+page.title(),mode,user.userId(),user.username(),"{}",filename);
        int hard=0,soft=0;
        if(mode.equals("cascade")){
            for(var row:plan.order){data.cleanupDelete(row.table,row.values);jdbc.update("DELETE FROM sys_business_deleted_record WHERE table_name=? AND record_id=? AND tenant_id=?",row.table,s(row.values.get(BusinessCleanupSql.key(row.table))),user.tenantId());hard++;}
        }else{
            var isolated=new HashSet<String>();for(var root:plan.roots){var single=new Plan();collect(root.table,root.values,single,true);if(independent(root,single))isolated.addAll(single.rows.keySet());}
            for(var row:plan.order)if(isolated.contains(identity(row.table,row.values))){data.cleanupDelete(row.table,row.values);hard++;}else if(!deleted(row.table,row.values.get(BusinessCleanupSql.key(row.table)))){
                jdbc.update("INSERT INTO sys_business_deleted_record(table_name,record_id,tenant_id,cleanup_id) VALUES(?,?,?,?)",row.table,s(row.values.get(BusinessCleanupSql.key(row.table))),user.tenantId(),operation);soft++;
            }
        }
        if (soft > 0) {
            PayrollMonthKeys.release(jdbc, operation);
            AttendanceMonthKeys.release(jdbc, operation);
        }
        if(hard==0&&soft==0)throw new ApiException(409,"所选记录已经软删除；可在清理记录中恢复，或重新预览后选择彻底删除");
        var result=new LinkedHashMap<String,Object>();result.put("id",operation);result.put("physicalDeleted",hard);result.put("softDeleted",soft);result.put("rootCount",plan.roots.size());result.put("tables",summaryTables(plan));result.put("restorable",soft>0);
         refreshCustomerTotals(plan.rows.values());
         jdbc.update("UPDATE sys_business_cleanup_history SET result_json=? WHERE id=?",json(result),operation);catalogCache.remove(user.tenantId());return result;
    })));}
    private List<Map<String,Object>> summaryTables(Plan plan){var counts=new LinkedHashMap<String,Integer>();for(var r:plan.order)counts.merge(r.table,1,Integer::sum);return counts.entrySet().stream().map(e->{Map<String,Object> r=new LinkedHashMap<>();r.put("table",e.getKey());r.put("label",DataTableRegistry.describe(e.getKey(),"").label());r.put("count",e.getValue());return r;}).toList();}
    private void refreshCustomerTotals(Collection<Row> affected){
        var customers=new HashSet<Long>();for(var r:affected){Object value=r.table.equals("oa_merchant")?r.values.get("id"):r.values.getOrDefault("customer_id",r.values.get("merchant_id"));if(value!=null)customers.add(Long.parseLong(value.toString()));}
        BusinessCleanupScope.business(()->{for(long customer:customers){recruitment.getObject().syncCustomer(customer);if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_crm_contract WHERE customer_id=? AND effective_version>0",Integer.class,customer)>0)contracts.getObject().syncCustomer(customer);else if(affected.stream().anyMatch(r->r.table.equals("oa_crm_contract")&&s(r.values.get("customer_id")).equals(""+customer)))jdbc.update("UPDATE oa_merchant SET contract_amount=0,received_amount=0,contract_expire_date=NULL,last_payment_date=NULL WHERE id=?",customer);}return null;});
    }
    private void writeBackup(String filename,Object value){try{Files.createDirectories(backups);Path path=backups.resolve(filename).normalize();if(!path.getParent().equals(backups))throw new IllegalArgumentException();try(var zip=new ZipOutputStream(Files.newOutputStream(path,StandardOpenOption.CREATE_NEW))){zip.putNextEntry(new ZipEntry("business-data.json"));zip.write(json(value).getBytes(StandardCharsets.UTF_8));zip.closeEntry();}}catch(Exception e){throw new ApiException(500,"清理前备份失败，未删除任何数据");}}
    public List<Map<String,Object>> history(){return raw(()->jdbc.queryForList("SELECT h.*,(SELECT COUNT(*) FROM sys_business_deleted_record d WHERE d.cleanup_id=h.id AND d.tenant_id=h.tenant_id) AS restorable_count FROM sys_business_cleanup_history h WHERE tenant_id=? ORDER BY create_time DESC,id DESC LIMIT 200",admin().tenantId()));}
    public Map<String,Object> restore(String id){
        var user=admin();
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_business_cleanup_history WHERE id=? AND tenant_id=? AND page_key IN (?,?)",Integer.class,id,user.tenantId(),ProjectDeletionService.PAGE,ProjectDeletionService.HANDOVER_PAGE)>0)
            return projectDeletion.getObject().restore(id);
        return raw(()->gate.exclusive(()->tx.execute(status->{
        var histories=jdbc.queryForList("SELECT * FROM sys_business_cleanup_history WHERE id=? AND tenant_id=? FOR UPDATE",id,admin().tenantId());if(histories.isEmpty())throw new ApiException(404,"清理记录不存在");
        var rows=jdbc.queryForList("SELECT * FROM sys_business_deleted_record WHERE cleanup_id=? AND tenant_id=? FOR UPDATE",id,admin().tenantId());if(rows.isEmpty())throw new ApiException(409,"本次清理没有可恢复的软删除记录");
        // Restore only when all retained parents are available; do not resume a separately deleted chain.
        Set<String> restored=new HashSet<>();for(var row:rows)restored.add(s(row.get("table_name"))+":"+s(row.get("record_id")));
        var affected=new ArrayList<Row>();for(var marker:rows){String table=s(marker.get("table_name"));var found=data.cleanupRows(table,BusinessCleanupSql.key(table),marker.get("record_id"),true,tenant());if(found.isEmpty())throw new ApiException(409,"部分原始记录已被物理删除，请从备份核对后处理");affected.add(new Row(table,found.get(0)));for(var rel:data.cleanupRelations())if(rel.table().equals(table)&&BusinessCleanupSql.TABLES.contains(rel.target())&&found.get(0).get(rel.column())!=null){var parent=data.cleanupRows(rel.target(),rel.targetColumn(),found.get(0).get(rel.column()),false,tenant());for(var p:parent)if(deleted(rel.target(),p.get(BusinessCleanupSql.key(rel.target())))&&!restored.contains(identity(rel.target(),p)))throw new ApiException(409,"仍有关联上游处于已删除状态，请先恢复上游清理批次");}}
        PayrollMonthKeys.restore(jdbc, id);
        AttendanceMonthKeys.restore(jdbc, id);
        int count=jdbc.update("DELETE FROM sys_business_deleted_record WHERE cleanup_id=? AND tenant_id=?",id,admin().tenantId());refreshCustomerTotals(affected);catalogCache.remove(admin().tenantId());return Map.of("restored",count,"id",id);
    })));}
    public byte[] backup(String id){return raw(()->{var rows=jdbc.queryForList("SELECT backup_name FROM sys_business_cleanup_history WHERE id=? AND tenant_id=?",id,admin().tenantId());if(rows.isEmpty())throw new ApiException(404,"清理记录不存在");Path path=backups.resolve(s(rows.get(0).get("backup_name"))).normalize();if(!path.getParent().equals(backups))throw new ApiException(400,"备份路径无效");try{return Files.readAllBytes(path);}catch(Exception e){throw new ApiException(404,"清理备份不存在");}});}
}
