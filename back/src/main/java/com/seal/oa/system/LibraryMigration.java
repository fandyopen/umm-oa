package com.seal.oa.system;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;
@Component @Order(13)
public class LibraryMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public LibraryMigration(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args)throws Exception{
        String iconKey="company_document_library_icons_v1";
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,iconKey)==0){
            // The previous document icon does not exist in the bundled SVG symbol set.
            // Preserve administrator-selected icons; repair the missing built-in one only.
            jdbc.update("UPDATE sys_module SET icon='iconfont-folder-open-fill' WHERE module_id IN(341720,341722) AND (icon='iconfont-wenjian' OR icon IS NULL OR icon='')");
            jdbc.update("UPDATE sys_module SET icon='iconfont-xiazai1' WHERE module_id=341721 AND (icon='iconfont-biaoge' OR icon IS NULL OR icon='')");
            jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",iconKey);
        }
        String key="company_document_library_v1";if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,key)>0)return;
        jdbc.execute("CREATE TABLE IF NOT EXISTS oa_shared_category(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NOT NULL,parent_id BIGINT,category_key VARCHAR(80) NOT NULL,name VARCHAR(100) NOT NULL,sort_no INT NOT NULL DEFAULT 0,UNIQUE(tenant_id,category_key))");
        try(var c=jdbc.getDataSource().getConnection()){String schema=c.getMetaData().getDatabaseProductName().equals("MySQL")?c.getCatalog():c.getSchema();
            for(var field:Map.of("category_id","BIGINT","remark","VARCHAR(2000)","update_by","BIGINT","update_time","DATETIME").entrySet())if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_shared_file' AND LOWER(column_name)=?",Integer.class,schema,field.getKey())==0)jdbc.execute("ALTER TABLE oa_shared_file ADD COLUMN "+field.getKey()+" "+field.getValue());}
        var tenants=jdbc.queryForList("SELECT tenant_id FROM sys_tenant",Long.class);
        for(long tenant:tenants){
            long company=category(tenant,null,"company","一、公司资料",1);category(tenant,company,"company-intro","企业介绍",1);category(tenant,company,"licenses","营业执照",2);category(tenant,company,"qualifications","许可资质",3);long banking=category(tenant,company,"banking-invoice","开户开票",4);category(tenant,banking,"bank-info","开户资料",1);category(tenant,banking,"invoice-info","开票资料",2);
            long training=category(tenant,null,"training","二、培训资料",2);category(tenant,training,"company-training","公司培训",1);category(tenant,training,"business-training","业务培训",2);
            long business=category(tenant,null,"business","三、商务模板",3),demand=category(tenant,business,"demand","需求对接",1);category(tenant,demand,"external-handover","对外沟通",1);category(tenant,demand,"internal-handover","对内交接",2);
            long quotes=category(tenant,business,"quotes","报价方案",2);category(tenant,quotes,"quote-standards","报价标准",1);category(tenant,quotes,"quote-templates","报价模板",2);
            long contracts=category(tenant,business,"contracts","合同模板",3);int sort=0;
            for(var item:List.of(Map.entry("risk-transfer","转移外包"),Map.entry("position-service","岗位外包"),Map.entry("recruitment-agency","代理招聘"),Map.entry("payroll-service","代发薪资"),Map.entry("other-contracts","其他模板")))category(tenant,contracts,item.getKey(),item.getValue(),++sort);
            long other=category(tenant,null,"uncategorized","未分类资料",99);jdbc.update("UPDATE oa_shared_file SET category_id=?,update_by=create_by,update_time=create_time WHERE tenant_id=? AND category_id IS NULL",other,tenant);
        }
        jdbc.update("UPDATE sys_module SET parent_id=0,path='/library',module_name='资料库',hidden=0,module_sort=6,redirect='/library/documents' WHERE module_id=341720");
        jdbc.update("UPDATE sys_module SET module_name='公司资料库',path='documents',module_sort=1 WHERE module_id=341722");jdbc.update("UPDATE sys_module SET module_sort=2 WHERE module_id=341721");
        jdbc.update("INSERT INTO sys_role_module(role_id,module_id) SELECT DISTINCT r.role_id,341720 FROM sys_role_module r WHERE r.module_id IN(341721,341722) AND NOT EXISTS(SELECT 1 FROM sys_role_module a WHERE a.role_id=r.role_id AND a.module_id=341720)");
        for(String action:List.of("edit","categories"))jdbc.update("INSERT INTO sys_module_action(module_id,action_code,action_name,permission_code,status) SELECT 341722,?,?,?,'0' WHERE NOT EXISTS(SELECT 1 FROM sys_module_action WHERE module_id=341722 AND action_code=?)",action,action.equals("edit")?"更新资料／备注":"管理资料目录","docs:shared:"+action,action);
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",key);
    }
    private long category(long tenant,Long parent,String key,String name,int sort){jdbc.update("INSERT INTO oa_shared_category(tenant_id,parent_id,category_key,name,sort_no) SELECT ?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_shared_category WHERE tenant_id=? AND category_key=?)",tenant,parent,key,name,sort,tenant,key);return jdbc.queryForObject("SELECT id FROM oa_shared_category WHERE tenant_id=? AND category_key=?",Long.class,tenant,key);}
}
