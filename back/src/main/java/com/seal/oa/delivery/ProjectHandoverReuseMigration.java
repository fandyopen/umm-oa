package com.seal.oa.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.JdbcMaps;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.sql.DatabaseMetaData;
import java.util.*;

/** A project adopts one approved handover version. An approved version can serve many projects. */
@Component @Order(31)
public class ProjectHandoverReuseMigration implements ApplicationRunner {
    public static final String KEY="project_handover_one_to_many_v1";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public ProjectHandoverReuseMigration(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    @Override public void run(ApplicationArguments args)throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()){
            boolean mysql=connection.getMetaData().getDatabaseProductName().equals("MySQL");
            String schema=mysql?connection.getCatalog():connection.getSchema();
            for(var column:Map.of("source_id","BIGINT NULL","source_version_no","INT NOT NULL DEFAULT 1").entrySet())
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE LOWER(table_schema)=LOWER(?) AND LOWER(table_name)='oa_project_handover' AND LOWER(column_name)=?",Integer.class,schema,column.getKey())==0)
                    jdbc.execute("ALTER TABLE oa_project_handover ADD COLUMN "+column.getKey()+" "+column.getValue());
            // The legacy origin is retained for old workflow contexts, but deleting that project must not delete a shared source.
            var constraints=new ArrayList<String>();boolean hasSetNull=false;
            try(var keys=connection.getMetaData().getImportedKeys(mysql?schema:null,mysql?null:schema,"oa_project_handover")){
                while(keys.next())if("project_id".equalsIgnoreCase(keys.getString("FKCOLUMN_NAME"))){
                    if(keys.getShort("DELETE_RULE")==DatabaseMetaData.importedKeySetNull)hasSetNull=true;
                    else constraints.add(keys.getString("FK_NAME"));
                }
            }
            for(String name:constraints){
                if(!name.matches("[A-Za-z0-9_]+"))throw new IllegalStateException("Unexpected handover constraint name");
                String quoted=mysql?"`"+name+"`":"\""+name+"\"";
                jdbc.execute("ALTER TABLE oa_project_handover DROP "+(mysql?"FOREIGN KEY ":"CONSTRAINT ")+quoted);
            }
            if(!hasSetNull)jdbc.execute("ALTER TABLE oa_project_handover ADD CONSTRAINT fk_handover_legacy_project FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE SET NULL");
        }
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS oa_project_handover_link (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL UNIQUE,
                    tenant_id BIGINT NOT NULL,
                    handover_id BIGINT NOT NULL,
                    handover_source_id BIGINT NOT NULL,
                    version_no INT NOT NULL,
                    snapshot_json LONGTEXT NOT NULL,
                    create_by BIGINT,
                    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY(project_id) REFERENCES oa_delivery_project(id) ON DELETE CASCADE,
                    FOREIGN KEY(handover_id) REFERENCES oa_project_handover(id),
                    FOREIGN KEY(handover_source_id) REFERENCES oa_project_handover(id)
                )
                """);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission_migration WHERE migration_key=?",Integer.class,KEY)>0)return;
        var rows=JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_project_handover ORDER BY version_no,id"));
        var roots=new HashMap<Long,Long>();
        for(var h:rows)if(h.get("projectId") instanceof Number project)roots.merge(project.longValue(),((Number)h.get("id")).longValue(),Math::min);
        var adopted=new LinkedHashMap<Long,Map<String,Object>>();
        for(var h:rows){
            long id=((Number)h.get("id")).longValue(),root=h.get("projectId") instanceof Number p?roots.get(p.longValue()):id;
            int version=Math.max(1,((Number)h.get("versionNo")).intValue());
            jdbc.update("UPDATE oa_project_handover SET source_id=?,source_version_no=? WHERE id=? AND source_id IS NULL",root,version,id);
            h.put("sourceId",root);h.put("sourceVersionNo",version);
            if(h.get("projectId") instanceof Number p && Set.of("approved","confirmed").contains(String.valueOf(h.get("status"))))adopted.put(p.longValue(),h);
        }
        for(var entry:adopted.entrySet()){
            var h=entry.getValue();
            jdbc.update("INSERT INTO oa_project_handover_link(project_id,tenant_id,handover_id,handover_source_id,version_no,snapshot_json,create_by) SELECT ?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM oa_project_handover_link WHERE project_id=?)",entry.getKey(),h.get("tenantId"),h.get("id"),h.get("sourceId"),h.get("sourceVersionNo"),json.writeValueAsString(h),h.get("createBy"),entry.getKey());
        }
        jdbc.update("INSERT INTO sys_permission_migration(migration_key) VALUES(?)",KEY);
    }
}
