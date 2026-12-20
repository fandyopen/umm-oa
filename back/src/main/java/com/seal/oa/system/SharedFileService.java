package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.seal.oa.common.JdbcMaps;
import com.seal.oa.common.JdbcGeneratedKeys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SharedFileService {
    static final long MODULE = 341722L;
    private final JdbcTemplate jdbc;
    private final Path root;
    private final SystemService system;

    public SharedFileService(JdbcTemplate jdbc, @Value("${app.shared-files-dir:./data/shared-files}") String directory,SystemService system) {
        this.jdbc = jdbc;
        this.root = Path.of(directory).toAbsolutePath().normalize();
        this.system=system;
    }

    public List<Map<String, Object>> list() {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT f.id, f.original_name, f.content_type, f.file_size, f.create_time,f.category_id,f.remark,
                       COALESCE(f.update_time,f.create_time) AS update_time,COALESCE(up.nick_name,u.nick_name) AS updater_name,u.nick_name AS creator_name
                FROM oa_shared_file f LEFT JOIN sys_user u ON u.user_id=f.create_by AND u.tenant_id=f.tenant_id
                LEFT JOIN sys_user up ON up.user_id=f.update_by AND up.tenant_id=f.tenant_id
                WHERE f.tenant_id=? ORDER BY COALESCE(f.update_time,f.create_time) DESC, f.id DESC
                """,tenant()));
    }

    @Transactional
    public Map<String, Object> upload(MultipartFile file) {
        validate(file);
        String name = file.getOriginalFilename() == null ? "资料" : file.getOriginalFilename().trim();
        if (name.isBlank() || name.length() > 255 || name.contains("/") || name.contains("\\") || name.contains("\r") || name.contains("\n"))
            throw new ApiException(400, "文件名无效");
        String key = UUID.randomUUID().toString().replace("-", "") + extension(name);
        Path target = root.resolve(key).normalize();
        try {
            Files.createDirectories(root);
            Files.copy(file.getInputStream(), target);
            KeyHolder keys = new GeneratedKeyHolder();
            jdbc.update(connection -> {
                var statement = connection.prepareStatement(
                        "INSERT INTO oa_shared_file(tenant_id,file_key,original_name,content_type,file_size,create_by) VALUES(?,?,?,?,?,?)",
                        java.sql.Statement.RETURN_GENERATED_KEYS);
                statement.setLong(1,tenant());statement.setString(2, key);
                statement.setString(3, name);
                statement.setString(4, contentType(file));
                statement.setLong(5, file.getSize());
                statement.setLong(6, AuthContext.userId());
                return statement;
            }, keys);
            long id = JdbcGeneratedKeys.requireLong(keys, "id", "文件记录保存失败：未返回文件编号");
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) try { Files.deleteIfExists(target); } catch (Exception ignored) { }
                    }
                });
            }
            return Map.of("id", id, "name", name);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            try { Files.deleteIfExists(target); } catch (Exception ignored) { }
            throw new ApiException(500, "资料保存失败");
        }
    }

    public ResponseEntity<Resource> download(long id) {
        return content(id,false);
    }
    public ResponseEntity<Resource> content(long id,boolean preview) {
        Map<String, Object> row = row(id);
        Path file = root.resolve(String.valueOf(row.get("fileKey"))).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new ApiException(404, "文件不存在");
        // Uploaded MIME headers are untrusted. Only inert, supported formats may be opened inline.
        String type = switch (extension(String.valueOf(row.get("originalName")))) {
            case ".pdf" -> "application/pdf";
            case ".png" -> "image/png";
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".gif" -> "image/gif";
            case ".webp" -> "image/webp";
            case ".bmp" -> "image/bmp";
            default -> "application/octet-stream";
        };
        boolean inline = preview && !type.equals("application/octet-stream");
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options","nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline?ContentDisposition.inline():ContentDisposition.attachment())
                        .filename(String.valueOf(row.get("originalName")), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(type)).body(new FileSystemResource(file));
    }

    @Transactional
    public void remove(long id) {
        Map<String, Object> row = row(id);
        jdbc.update("DELETE FROM oa_shared_file WHERE id=? AND tenant_id=?", id,tenant());
        Path file = root.resolve(String.valueOf(row.get("fileKey"))).normalize();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { Files.deleteIfExists(file); } catch (Exception ignored) { }
            }
        });
    }

    private Map<String, Object> row(long id) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_shared_file WHERE id=? AND tenant_id=?", id,tenant()));
        if (rows.isEmpty()) throw new ApiException(404, "资料不存在");
        return rows.get(0);
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new ApiException(400, "请选择要上传的文件");
        if (file.getSize() > 50 * 1024 * 1024) throw new ApiException(400, "共享资料不能超过50MB");
    }
    private long tenant(){return system.requireCurrentUser().tenantId();}
    public List<Map<String,Object>> categories(){return JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_shared_category WHERE tenant_id=? ORDER BY sort_no,id",tenant()));}
    @Transactional public Map<String,Object> upload(MultipartFile file,Long category,String remark){var saved=upload(file);metadata(((Number)saved.get("id")).longValue(),category,remark);return saved;}
    @Transactional public void metadata(long id,Long category,String remark){
        row(id);if(category==null)category=jdbc.queryForObject("SELECT id FROM oa_shared_category WHERE tenant_id=? AND category_key='uncategorized'",Long.class,tenant());
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_shared_category WHERE tenant_id=? AND id=?",Integer.class,tenant(),category)!=1)throw new ApiException(400,"资料目录不存在");
        if(remark==null)remark="";if(remark.length()>2000)throw new ApiException(400,"备注最多2000字");
        jdbc.update("UPDATE oa_shared_file SET category_id=?,remark=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",category,remark,AuthContext.userId(),id,tenant());
    }
    @Transactional public void replace(long id,MultipartFile file,Long category,String remark){
        var previous=row(id);var added=upload(file,category,remark);long fresh=((Number)added.get("id")).longValue();var current=row(fresh);
        jdbc.update("DELETE FROM oa_shared_file WHERE id=? AND tenant_id=?",fresh,tenant());
        jdbc.update("UPDATE oa_shared_file SET file_key=?,original_name=?,content_type=?,file_size=?,category_id=?,remark=?,update_by=?,update_time=CURRENT_TIMESTAMP WHERE id=? AND tenant_id=?",current.get("fileKey"),current.get("originalName"),current.get("contentType"),current.get("fileSize"),current.get("categoryId"),current.get("remark"),AuthContext.userId(),id,tenant());
        Path old=root.resolve(String.valueOf(previous.get("fileKey"))).normalize();if(old.startsWith(root))TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){try{Files.deleteIfExists(old);}catch(Exception ignored){}}});
    }
    @Transactional public Map<String,Object> category(Long id,Map<String,Object> body){
        String name=String.valueOf(body.getOrDefault("name","")).trim();if(name.isBlank()||name.length()>100)throw new ApiException(400,"目录名称须为1至100字");
        Long parent=body.get("parentId")==null?null:Long.valueOf(String.valueOf(body.get("parentId")));int sort=body.get("sortNo")==null?0:Integer.parseInt(String.valueOf(body.get("sortNo")));
        var parents=new java.util.HashMap<Long,Long>();for(var c:categories())parents.put(((Number)c.get("id")).longValue(),c.get("parentId")==null?null:((Number)c.get("parentId")).longValue());
        Long walk=parent;var seen=new java.util.HashSet<Long>();int depth=0;while(walk!=null){if(!parents.containsKey(walk)||!seen.add(walk)||walk.equals(id)||++depth>8)throw new ApiException(400,"目录层级无效或超过8级");walk=parents.get(walk);}
        if(id!=null){if(!parents.containsKey(id))throw new ApiException(404,"目录不存在");jdbc.update("UPDATE oa_shared_category SET name=?,parent_id=?,sort_no=? WHERE id=? AND tenant_id=?",name,parent,sort,id,tenant());return Map.of("id",id);}
        var keys=new GeneratedKeyHolder();Long parentId=parent;jdbc.update(c->{var s=c.prepareStatement("INSERT INTO oa_shared_category(tenant_id,parent_id,category_key,name,sort_no) VALUES(?,?,?,?,?)",new String[]{"id"});s.setLong(1,tenant());s.setObject(2,parentId);s.setString(3,UUID.randomUUID().toString());s.setString(4,name);s.setInt(5,sort);return s;},keys);return Map.of("id",JdbcGeneratedKeys.requireLong(keys,"目录创建失败"));
    }
    @Transactional public void removeCategory(long id){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_shared_category WHERE id=? AND tenant_id=? AND category_key='uncategorized'",Integer.class,id,tenant())>0)throw new ApiException(409,"未分类目录用于兼容旧资料，不能删除");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM oa_shared_category WHERE parent_id=? AND tenant_id=?",Integer.class,id,tenant())>0||jdbc.queryForObject("SELECT COUNT(*) FROM oa_shared_file WHERE category_id=? AND tenant_id=?",Integer.class,id,tenant())>0)throw new ApiException(409,"目录包含子目录或资料，请先移动资料并清空子目录");jdbc.update("DELETE FROM oa_shared_category WHERE id=? AND tenant_id=?",id,tenant());
    }
    public Map<String,Object> previewText(long id){
        var r=row(id);String name=String.valueOf(r.get("originalName")).toLowerCase();if(!name.endsWith(".docx"))throw new ApiException(400,"该格式请下载查看");
        Path file=root.resolve(String.valueOf(r.get("fileKey"))).normalize();if(!file.startsWith(root))throw new ApiException(400,"文件路径无效");
        try(var zip=new java.util.zip.ZipInputStream(Files.newInputStream(file))){java.util.zip.ZipEntry entry;while((entry=zip.getNextEntry())!=null)if(entry.getName().equals("word/document.xml")){
            byte[] bytes=zip.readNBytes(5*1024*1024+1);if(bytes.length>5*1024*1024)throw new ApiException(400,"文档内容过大，请下载查看");
            var factory=javax.xml.stream.XMLInputFactory.newFactory();factory.setProperty(javax.xml.stream.XMLInputFactory.SUPPORT_DTD,false);factory.setProperty("javax.xml.stream.isSupportingExternalEntities",false);
            var xml=factory.createXMLStreamReader(new java.io.ByteArrayInputStream(bytes));StringBuilder text=new StringBuilder();while(xml.hasNext()){int event=xml.next();if(event==javax.xml.stream.XMLStreamConstants.CHARACTERS)text.append(xml.getText());else if(event==javax.xml.stream.XMLStreamConstants.END_ELEMENT&&xml.getLocalName().equals("p"))text.append('\n');}xml.close();return Map.of("text",text.toString());
        }}catch(ApiException e){throw e;}catch(Exception e){throw new ApiException(400,"文档预览失败，请下载后查看");}throw new ApiException(400,"文档缺少正文，请下载查看");
    }

    private String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase();
    }

    private String contentType(MultipartFile file) {
        return file.getContentType() == null || file.getContentType().isBlank() ? "application/octet-stream" : file.getContentType();
    }
}
