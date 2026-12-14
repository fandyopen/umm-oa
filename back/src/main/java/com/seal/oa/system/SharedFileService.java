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

    public SharedFileService(JdbcTemplate jdbc, @Value("${app.shared-files-dir:./data/shared-files}") String directory) {
        this.jdbc = jdbc;
        this.root = Path.of(directory).toAbsolutePath().normalize();
    }

    public List<Map<String, Object>> list() {
        return JdbcMaps.camelCase(jdbc.queryForList("""
                SELECT f.id, f.original_name, f.content_type, f.file_size, f.create_time,
                       u.nick_name AS creator_name
                FROM oa_shared_file f LEFT JOIN sys_user u ON u.user_id=f.create_by
                WHERE f.tenant_id=1 ORDER BY f.create_time DESC, f.id DESC
                """));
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
                        "INSERT INTO oa_shared_file(tenant_id,file_key,original_name,content_type,file_size,create_by) VALUES(1,?,?,?,?,?)",
                        java.sql.Statement.RETURN_GENERATED_KEYS);
                statement.setString(1, key);
                statement.setString(2, name);
                statement.setString(3, contentType(file));
                statement.setLong(4, file.getSize());
                statement.setLong(5, AuthContext.userId());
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
        Map<String, Object> row = row(id);
        Path file = root.resolve(String.valueOf(row.get("fileKey"))).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new ApiException(404, "文件不存在");
        String type = String.valueOf(row.get("contentType"));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(String.valueOf(row.get("originalName")), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(type)).body(new FileSystemResource(file));
    }

    @Transactional
    public void remove(long id) {
        Map<String, Object> row = row(id);
        jdbc.update("DELETE FROM oa_shared_file WHERE id=? AND tenant_id=1", id);
        Path file = root.resolve(String.valueOf(row.get("fileKey"))).normalize();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { Files.deleteIfExists(file); } catch (Exception ignored) { }
            }
        });
    }

    private Map<String, Object> row(long id) {
        List<Map<String, Object>> rows = JdbcMaps.camelCase(jdbc.queryForList("SELECT * FROM oa_shared_file WHERE id=? AND tenant_id=1", id));
        if (rows.isEmpty()) throw new ApiException(404, "资料不存在");
        return rows.get(0);
    }

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new ApiException(400, "请选择要上传的文件");
        if (file.getSize() > 50 * 1024 * 1024) throw new ApiException(400, "共享资料不能超过50MB");
    }

    private String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase();
    }

    private String contentType(MultipartFile file) {
        return file.getContentType() == null || file.getContentType().isBlank() ? "application/octet-stream" : file.getContentType();
    }
}
