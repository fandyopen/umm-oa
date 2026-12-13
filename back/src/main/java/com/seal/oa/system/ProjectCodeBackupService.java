package com.seal.oa.system;

import com.seal.oa.auth.AuthContext;
import com.seal.oa.common.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class ProjectCodeBackupService {
    private static final Pattern NAME = Pattern.compile("umm-oa-code-backup-[0-9]{8}-[0-9]{4}(?:-[0-9]{2})?(?:-before-restore(?:-[0-9]{2})?)?(?:-[a-f0-9]{8})?\\.zip");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT);
    private final SystemService system;
    private final CustomerCleanupGate gate;
    private final ObjectMapper json;
    private final Path backupDirectory;
    private final Path projectDirectory;
    private final BackupDisplayNames displayNames;

    public ProjectCodeBackupService(SystemService system, CustomerCleanupGate gate, ObjectMapper json,
            @Value("${app.project-code-backup-dir:./data/project-code-backups}") String backupDirectory) {
        this.system = system;
        this.gate = gate;
        this.json = json;
        this.backupDirectory = Path.of(backupDirectory).toAbsolutePath().normalize();
        this.displayNames = new BackupDisplayNames(this.backupDirectory, json);
        this.projectDirectory = this.backupDirectory.getParent().getParent();
    }

    private void requireAdmin() {
        if (AuthContext.get() == null) throw new ApiException(401, "请先登录");
        var user = system.requireCurrentUser();
        if (!system.isSuperAdminIdentity(user.userId())) throw new ApiException(403, "项目代码备份与恢复仅限固定超级管理员使用");
    }

    public synchronized Map<String,Object> list() {
        requireAdmin();
        ensureDirectory();
        List<Map<String,Object>> backups = new ArrayList<>();
        try (var paths = Files.list(backupDirectory)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> !Files.isSymbolicLink(path))
                    .filter(path -> NAME.matcher(path.getFileName().toString()).matches())
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed())
                    .forEach(path -> {
                        try {
                            Map<String,Object> row = new LinkedHashMap<>();
                            row.put("name", path.getFileName().toString());
                            row.put("displayName", displayNames.get(path.getFileName().toString()));
                            row.put("size", Files.size(path));
                            row.put("modifiedAt", Files.getLastModifiedTime(path).toInstant().toString());
                            backups.add(row);
                        } catch (IOException ignored) { }
                    });
        } catch (IOException exception) {
            throw new ApiException(500, "读取项目代码备份目录失败");
        }
        Path distIndex = projectDirectory.resolve("src/dist/index.html");
        Path jar = projectDirectory.resolve("back/umm-oa-back.jar");
        if (!Files.isRegularFile(distIndex) || !Files.isRegularFile(jar))
            throw new ApiException(500, "当前线上前端或后端文件不完整，无法读取代码版本");
        try {
            String version = currentVersion(distIndex, jar);
            for (Map<String,Object> backup : backups) {
                Path archive = backupDirectory.resolve(String.valueOf(backup.get("name")));
                try {
                    backup.put("current", version.equals(archiveVersion(archive)));
                } catch (Exception ignored) {
                    backup.put("current", false);
                }
            }
            String modifiedAt = Files.getLastModifiedTime(jar).toInstant().toString();
            return Map.of("backupDirectory", backupDirectory.toString(), "currentVersion", version,
                    "currentVersionAt", modifiedAt, "backups", backups);
        } catch (Exception exception) {
            throw new ApiException(500, "计算当前项目代码版本失败");
        }
    }

    private void updateDigest(MessageDigest digest, Path file) throws IOException {
        digest.update(file.getFileName().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
        }
    }

    private String currentVersion(Path distIndex, Path jar) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        updateDigest(digest, distIndex);
        updateDigest(digest, jar);
        return java.util.HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }

    private String archiveVersion(Path archive) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            updateDigest(digest, zip, "src/dist/index.html");
            updateDigest(digest, zip, "back/umm-oa-back.jar");
        }
        return java.util.HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }

    private void updateDigest(MessageDigest digest, ZipFile zip, String name) throws IOException {
        var entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) throw new IOException("备份缺少版本文件");
        digest.update(Path.of(name).getFileName().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (InputStream input = zip.getInputStream(entry)) {
            byte[] buffer = new byte[1024 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
        }
    }

    public synchronized Map<String,Object> create() {
        requireAdmin();
        String name = gate.exclusive(() -> createArchive(""));
        Path file = resolve(name);
        return Map.of("name", name, "size", size(file));
    }

    public synchronized Map<String,Object> rename(String name, String displayName) {
        requireAdmin();
        Path archive = resolve(name);
        if (Files.isSymbolicLink(archive) || !Files.isRegularFile(archive)) throw new ApiException(404, "所选项目代码备份不存在");
        displayNames.update(name, displayName);
        return Map.of("name", name, "displayName", displayNames.get(name));
    }

    public synchronized Map<String,Object> restore(String name, String confirmation) {
        requireAdmin();
        Path archive = resolve(name);
        if (!Objects.equals(name, confirmation) && !Objects.equals(displayNames.get(name), confirmation))
            throw new ApiException(400, "请输入项目代码备份版本名称以确认恢复");
        if (Files.isSymbolicLink(archive) || !Files.isRegularFile(archive)) throw new ApiException(404, "所选项目代码备份不存在");
        String requestId = UUID.randomUUID().toString().replace("-", "");
        return gate.exclusive(() -> startRestore(requestId, name));
    }

    public Map<String,Object> restoreStatus(String requestId) {
        requireAdmin();
        if (requestId == null || !requestId.matches("[a-f0-9]{32}")) throw new ApiException(400, "无效的代码恢复任务编号");
        Path statusFile = backupDirectory.resolve("restore-status").resolve(requestId + ".json").normalize();
        if (!statusFile.startsWith(backupDirectory) || Files.isSymbolicLink(statusFile) || !Files.isRegularFile(statusFile))
            return Map.of("state", "running");
        try { return json.readValue(Files.readString(statusFile), new TypeReference<>() {}); }
        catch (Exception exception) { throw new ApiException(500, "读取代码恢复任务状态失败"); }
    }

    private Map<String,Object> startRestore(String requestId, String name) {
        ensureDirectory();
        try {
            Path statusDir = backupDirectory.resolve("restore-status");
            Files.createDirectories(statusDir);
            Files.writeString(statusDir.resolve(requestId + ".json"), "{\"state\":\"running\"}");
            Process process = new ProcessBuilder("sudo", "-n", "/usr/local/sbin/oa-umm-start-code-restore", requestId, name)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("启动代码恢复任务超时");
            }
            if (process.exitValue() != 0) throw new IOException("启动代码恢复任务失败，请检查 sudo 授权");
            return Map.of("operationId", requestId, "name", name, "state", "running");
        } catch (Exception exception) {
            try { Files.deleteIfExists(backupDirectory.resolve("restore-status").resolve(requestId + ".json")); } catch (IOException ignored) { }
            throw new ApiException(503, "无法启动项目代码恢复任务：" + message(exception));
        }
    }

    public synchronized Map<String,Object> delete(List<String> names) {
        requireAdmin();
        if (names == null || names.isEmpty() || names.size() > 100) throw new ApiException(400, "请选择1到100个项目代码备份");
        List<Path> files = names.stream().distinct().map(this::resolve).toList();
        if (files.stream().anyMatch(path -> Files.isSymbolicLink(path) || !Files.isRegularFile(path)))
            throw new ApiException(404, "部分项目代码备份不存在或不是普通文件");
        Path staging = backupDirectory.resolve(".delete-" + UUID.randomUUID());
        Map<Path,Path> moved = new LinkedHashMap<>();
        try {
            Files.createDirectory(staging);
            for (Path file : files) {
                Path staged = staging.resolve(file.getFileName());
                Files.move(file, staged, StandardCopyOption.ATOMIC_MOVE);
                moved.put(file, staged);
            }
        } catch (Exception exception) {
            moved.forEach((original, staged) -> {
                try { Files.move(staged, original, StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            });
            deleteTree(staging);
            throw new ApiException(500, "无法准备项目代码备份删除操作");
        }
        try {
            for (Path staged : moved.values()) Files.delete(staged);
            Files.delete(staging);
        } catch (IOException exception) {
            throw new ApiException(500, "部分项目代码备份删除失败，请刷新列表核对");
        }
        displayNames.remove(names);
        return Map.of("deleted", moved.size(), "names", names.stream().distinct().toList());
    }

    private String createArchive(String suffix) {
        ensureDirectory();
        String stamp = ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(STAMP);
        String base = "umm-oa-code-backup-" + stamp + suffix;
        Path output = backupDirectory.resolve(base + ".zip");
        for (int suffixNumber = 1; Files.exists(output); suffixNumber++) {
            output = backupDirectory.resolve(base + String.format(Locale.ROOT, "-%02d", suffixNumber) + ".zip");
        }
        Path dist = projectDirectory.resolve("src/dist");
        Path jar = projectDirectory.resolve("back/umm-oa-back.jar");
        if (!Files.isRegularFile(dist.resolve("index.html")) || !Files.isRegularFile(jar))
            throw new ApiException(409, "当前线上前端 dist 或后端 JAR 不完整，无法备份代码");
        try (var zip = new ZipOutputStream(Files.newOutputStream(output))) {
            try (var paths = Files.walk(dist)) {
                paths.filter(Files::isRegularFile).filter(file -> !Files.isSymbolicLink(file)).forEach(file -> addZipFile(zip, file));
            }
            addZipFile(zip, jar);
            zip.finish();
            return output.getFileName().toString();
        } catch (Exception exception) {
            try { Files.deleteIfExists(output); } catch (IOException ignored) { }
            throw new ApiException(500, "创建项目代码备份失败：" + message(exception));
        }
    }

    private void addZipFile(ZipOutputStream zip, Path file) {
        try {
            zip.putNextEntry(new ZipEntry(projectDirectory.relativize(file).toString().replace('\\', '/')));
            Files.copy(file, zip);
            zip.closeEntry();
        } catch (IOException exception) {
            throw new IllegalStateException("无法读取项目文件", exception);
        }
    }

    private Path resolve(String name) {
        if (name == null || !NAME.matcher(name).matches()) throw new ApiException(400, "无效的项目代码备份名称");
        Path path = backupDirectory.resolve(name).normalize();
        if (!Objects.equals(path.getParent(), backupDirectory)) throw new ApiException(400, "无效的项目代码备份路径");
        return path;
    }
    private void ensureDirectory() {
        try { Files.createDirectories(backupDirectory); }
        catch (IOException exception) { throw new ApiException(500, "无法创建项目代码备份目录"); }
    }
    private long size(Path path) { try { return Files.size(path); } catch (IOException ignored) { return 0; } }
    private String message(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "请检查目录权限和系统服务状态" : message.length() > 1500 ? message.substring(0, 1500) : message;
    }
    private void deleteTree(Path path) {
        if (path == null || !Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(item -> {
                try { Files.deleteIfExists(item); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }
}
