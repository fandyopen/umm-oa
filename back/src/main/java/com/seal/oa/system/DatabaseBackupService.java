package com.seal.oa.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.auth.AuthContext;
import com.seal.oa.auth.AuthSessionEpoch;
import com.seal.oa.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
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
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;

@Service
public class DatabaseBackupService {
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<BusinessCleanupMigration> cleanupMigration;
    private static final Pattern BACKUP_NAME = Pattern.compile("(?:umm-oa-db-backup|umm_oa_(?:dev|prod|h2))-[0-9]{8}-[0-9]{4}(?:-[0-9]{2})?\\.sql\\.gz");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT);
    private static final Pattern MYSQL_URL = Pattern.compile("^jdbc:mysql://([^/:?]+)(?::([0-9]+))?/([^?;]+).*$", Pattern.CASE_INSENSITIVE);

    private final DataSource dataSource;
    private final SystemService system;
    private final AuthSessionEpoch sessionEpoch;
    private final CustomerCleanupGate gate;
    private final Path backupDirectory;
    private final BackupDisplayNames displayNames;
    private final String jdbcUrl;
    private final String username;
    private final String password;

    public DatabaseBackupService(DataSource dataSource, SystemService system, AuthSessionEpoch sessionEpoch, CustomerCleanupGate gate, ObjectMapper json,
            @Value("${spring.datasource.url}") String jdbcUrl,
            @Value("${spring.datasource.username:}") String username,
            @Value("${spring.datasource.password:}") String password,
            @Value("${app.database-backup-dir:./data/database-backups}") String backupDirectory) {
        this.dataSource = dataSource;
        this.system = system;
        this.sessionEpoch = sessionEpoch;
        this.gate = gate;
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.backupDirectory = Path.of(backupDirectory).toAbsolutePath().normalize();
        this.displayNames = new BackupDisplayNames(this.backupDirectory, json);
    }

    private SystemService.UserAccount admin() {
        if (AuthContext.get() == null) throw new ApiException(401, "请先登录");
        var user = system.requireCurrentUser();
        if (!system.isSuperAdminIdentity(user.userId())) throw new ApiException(403, "数据库备份与恢复仅限固定超级管理员使用");
        return user;
    }

    public synchronized Map<String,Object> list() {
        admin();
        ensureDirectory();
        String currentBackup = readCurrentBackupName();
        List<Map<String,Object>> backups = new ArrayList<>();
        try (var paths = Files.list(backupDirectory)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> !Files.isSymbolicLink(path))
                    .filter(path -> BACKUP_NAME.matcher(path.getFileName().toString()).matches())
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed())
                    .forEach(path -> {
                        try {
                            Map<String,Object> item = new LinkedHashMap<>();
                            item.put("name", path.getFileName().toString());
                            item.put("displayName", displayNames.get(path.getFileName().toString()));
                            item.put("size", Files.size(path));
                            item.put("modifiedAt", Files.getLastModifiedTime(path).toInstant().toString());
                            item.put("current", path.getFileName().toString().equals(currentBackup));
                            item.put("currentKnown", !currentBackup.isBlank());
                            backups.add(item);
                        } catch (IOException ignored) { }
                    });
        } catch (IOException exception) {
            throw new ApiException(500, "读取数据库备份目录失败");
        }
        String currentDatabase = currentDatabaseName();
        List<Map<String, String>> databases = isMySql()
                ? List.of(Map.of("name", "umm_oa_dev", "label", "开发库"),
                        Map.of("name", "umm_oa_prod", "label", "生产库"))
                : List.of();
        return Map.of("databaseType", databaseType(), "currentDatabase", currentDatabase,
                "currentBackup", currentBackup, "databases", databases,
                "backupDirectory", backupDirectory.toString(), "backups", backups);
    }

    public synchronized Map<String,Object> switchDatabase(String target) {
        admin();
        if (!isMySql()) throw new ApiException(501, "数据库切换仅支持 MySQL 环境");
        if (!List.of("umm_oa_dev", "umm_oa_prod").contains(target)) {
            throw new ApiException(400, "只能切换到 umm_oa_dev 或 umm_oa_prod");
        }
        String current = currentDatabaseName();
        if (target.equals(current)) throw new ApiException(409, "所选数据库已经是当前连接数据库");

        Path errors = null;
        try {
            ensureDirectory();
            errors = Files.createTempFile(backupDirectory, ".umm-oa-db-switch-", ".log");
            String switchTarget = "umm_oa_prod".equals(target) ? "prod" : "dev";
            Process process = new ProcessBuilder("sudo", "-n", "/usr/local/sbin/oa-umm-start-db-switch", switchTarget)
                    .redirectErrorStream(true).redirectOutput(errors.toFile()).start();
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("启动数据库切换任务超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException(readError(errors));
            }
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("currentDatabase", current);
            result.put("targetDatabase", target);
            result.put("switching", true);
            return result;
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(503, "无法启动数据库切换任务：" + safeMessage(exception));
        } finally {
            deleteQuietly(errors);
        }
    }

    public synchronized Map<String,Object> rename(String name, String displayName) {
        admin();
        Path backup = resolveBackup(name);
        if (!Files.isRegularFile(backup) || Files.isSymbolicLink(backup)) throw new ApiException(404, "所选数据库备份不存在");
        displayNames.update(name, displayName);
        return Map.of("name", name, "displayName", displayNames.get(name));
    }

    public synchronized Map<String,Object> create() {
        var user = admin();
        String name = gate.exclusive(this::createBackupFile);
        writeCurrentBackupName(name);
        Path file = resolveBackup(name);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("name", name);
        result.put("size", size(file));
        result.put("databaseType", databaseType());
        result.put("createdBy", user.nickname() == null ? user.username() : user.nickname());
        return result;
    }

    public synchronized Map<String,Object> delete(List<String> names) {
        admin();
        if (names == null || names.isEmpty() || names.size() > 100) {
            throw new ApiException(400, "请选择1到100个备份文件");
        }
        List<Path> files = new ArrayList<>();
        for (String name : names.stream().distinct().toList()) {
            Path file = resolveBackup(name);
            if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) {
                throw new ApiException(404, "备份文件不存在或不是普通文件：" + name);
            }
            files.add(file);
        }
        if (files.isEmpty()) throw new ApiException(400, "请选择要删除的备份文件");

        Path staging = backupDirectory.resolve(".delete-" + java.util.UUID.randomUUID());
        Map<Path,Path> staged = new LinkedHashMap<>();
        try {
            Files.createDirectory(staging);
            for (Path file : files) {
                Path moved = staging.resolve(file.getFileName());
                Files.move(file, moved, StandardCopyOption.ATOMIC_MOVE);
                staged.put(file, moved);
            }
        } catch (Exception exception) {
            for (Map.Entry<Path,Path> entry : staged.entrySet()) {
                try { Files.move(entry.getValue(), entry.getKey(), StandardCopyOption.REPLACE_EXISTING); }
                catch (IOException ignored) { }
            }
            deleteQuietly(staging);
            throw new ApiException(500, "无法准备备份删除操作：" + safeMessage(exception));
        }
        try {
            for (Path moved : staged.values()) Files.delete(moved);
            Files.delete(staging);
        } catch (IOException exception) {
            throw new ApiException(500, "部分备份删除失败，请刷新列表核对文件状态");
        }
        for (String database : List.of("umm_oa_dev", "umm_oa_prod", "umm_oa_h2")) {
            Path marker = backupDirectory.resolve(".current-backup-" + database);
            try {
                String active = Files.isRegularFile(marker) ? Files.readString(marker).trim() : "";
                if (names.contains(active)) deleteQuietly(marker);
            } catch (IOException ignored) { }
        }
        displayNames.remove(names);
        return Map.of("deleted", staged.size(), "names", names.stream().distinct().toList());
    }

    public synchronized Map<String,Object> restore(String backupName, String confirmation) {
        admin();
        Path backup = resolveBackup(backupName);
        if (!Objects.equals(backupName, confirmation) && !Objects.equals(displayNames.get(backupName), confirmation))
            throw new ApiException(400, "请输入所选备份的版本名称以确认恢复");
        if (!Files.isRegularFile(backup) || Files.isSymbolicLink(backup)) throw new ApiException(404, "所选数据库备份不存在");

        gate.exclusive(() -> {
            restoreUnderGate(backup);
            return null;
        });
        writeCurrentBackupName(backupName);
        sessionEpoch.invalidateAll();
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("restored", backupName);
        result.put("databaseType", databaseType());
        result.put("sessionsInvalidated", true);
        return result;
    }

    private void restoreUnderGate(Path backup) {
        Path sql = null;
        try {
            ensureDirectory();
            sql = Files.createTempFile(backupDirectory, ".umm-oa-restore-", ".sql");
            try (var input = new GZIPInputStream(new BufferedInputStream(Files.newInputStream(backup)));
                 var output = new BufferedOutputStream(Files.newOutputStream(sql, StandardOpenOption.TRUNCATE_EXISTING))) {
                input.transferTo(output);
            }
            if (isH2()) restoreH2(sql);
            else if (isMySql()) restoreMySql(sql);
            else throw new ApiException(501, "当前数据库类型暂不支持在线恢复");
            // Older backups predate business cleanup; recreate its additive metadata before ordinary queries resume.
            BusinessCleanupScope.raw(()->{cleanupMigration.getObject().run(null);return null;});
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(500, "数据库恢复失败：" + safeMessage(exception));
        } finally {
            if (sql != null) try { Files.deleteIfExists(sql); } catch (IOException ignored) { }
        }
    }

    private String createBackupFile() {
        ensureDirectory();
        String name = nextBackupName();
        Path raw = null;
        Path compressed = resolveBackup(name);
        try {
            raw = Files.createTempFile(backupDirectory, ".umm-oa-backup-", ".sql");
            if (isH2()) dumpH2(raw);
            else if (isMySql()) dumpMySql(raw);
            else throw new ApiException(501, "当前数据库类型暂不支持在线备份");
            try (var input = new BufferedInputStream(Files.newInputStream(raw));
                 var output = new GZIPOutputStream(new BufferedOutputStream(Files.newOutputStream(compressed, StandardOpenOption.CREATE_NEW)))) {
                input.transferTo(output);
            }
            return name;
        } catch (ApiException exception) {
            deleteQuietly(compressed);
            throw exception;
        } catch (Exception exception) {
            deleteQuietly(compressed);
            throw new ApiException(500, "数据库备份失败：" + safeMessage(exception));
        } finally {
            deleteQuietly(raw);
        }
    }

    private String nextBackupName() {
        String database = currentDatabaseName();
        String prefix = database.isBlank() ? "umm_oa_h2" : database;
        String base = prefix + "-" + ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(STAMP);
        for (int suffix = 0; suffix < 100; suffix++) {
            String name = base + (suffix == 0 ? "" : String.format(Locale.ROOT, "-%02d", suffix)) + ".sql.gz";
            if (!Files.exists(backupDirectory.resolve(name))) return name;
        }
        throw new ApiException(409, "本分钟内备份次数过多，请稍后再试");
    }

    private void dumpH2(Path output) throws Exception {
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("SCRIPT DROP TO '" + sqlPath(output) + "'");
        }
    }

    private void restoreH2(Path input) throws Exception {
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("RUNSCRIPT FROM '" + sqlPath(input) + "'");
        }
    }

    private void dumpMySql(Path output) throws Exception {
        Matcher matcher = MYSQL_URL.matcher(jdbcUrl);
        if (!matcher.matches()) throw new ApiException(400, "无法解析当前 MySQL 数据库连接地址");
        List<String> command = new ArrayList<>(List.of("mysqldump", "--single-transaction", "--routines", "--events", "--triggers", "--add-drop-table", "--hex-blob", "--default-character-set=utf8mb4",
                "--host=" + matcher.group(1), "--user=" + username, "--databases", matcher.group(3)));
        if (matcher.group(2) != null) command.add("--port=" + matcher.group(2));
        runCommand(command, output, null);
    }

    private void restoreMySql(Path input) throws Exception {
        Matcher matcher = MYSQL_URL.matcher(jdbcUrl);
        if (!matcher.matches()) throw new ApiException(400, "无法解析当前 MySQL 数据库连接地址");
        List<String> command = new ArrayList<>(List.of("mysql", "--default-character-set=utf8mb4", "--host=" + matcher.group(1), "--user=" + username));
        if (matcher.group(2) != null) command.add("--port=" + matcher.group(2));
        runCommand(command, null, input);
        // Drop pooled connections whose sessions may reference replaced tables.
        HikariDataSource hikari = dataSource instanceof HikariDataSource direct ? direct : dataSource.isWrapperFor(HikariDataSource.class) ? dataSource.unwrap(HikariDataSource.class) : null;
        if (hikari != null && hikari.getHikariPoolMXBean() != null) {
            hikari.getHikariPoolMXBean().softEvictConnections();
        }
    }

    private void runCommand(List<String> command, Path output, Path input) throws Exception {
        Path errors = Files.createTempFile(backupDirectory, ".umm-oa-db-command-", ".err");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(errors.toFile());
            if (output != null) builder.redirectOutput(output.toFile());
            if (input != null) builder.redirectInput(input.toFile());
            builder.environment().put("MYSQL_PWD", password);
            Process process = builder.start();
            if (!process.waitFor(10, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("数据库工具执行超时");
            }
            if (process.exitValue() != 0) throw new IOException(readError(errors));
        } finally {
            deleteQuietly(errors);
        }
    }

    private String readError(Path path) {
        try {
            String text = Files.readString(path);
            return text.length() > 1500 ? text.substring(0, 1500) : text;
        } catch (IOException ignored) { return "数据库命令执行失败"; }
    }

    private String databaseType() {
        if (isH2()) return "H2";
        if (isMySql()) return "MySQL";
        return "未知";
    }
    private String currentDatabaseName() {
        if (!isMySql()) return "";
        Matcher matcher = MYSQL_URL.matcher(jdbcUrl);
        return matcher.matches() ? matcher.group(3) : "";
    }
    private boolean isH2() { return jdbcUrl.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:"); }
    private boolean isMySql() { return jdbcUrl.toLowerCase(Locale.ROOT).startsWith("jdbc:mysql:"); }
    private String sqlPath(Path path) { return path.toAbsolutePath().toString().replace("\\", "/").replace("'", "''"); }
    private long size(Path path) { try { return Files.size(path); } catch (IOException ignored) { return 0L; } }
    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) return "请检查数据库工具、文件权限和连接配置";
        return message.length() > 1500 ? message.substring(0, 1500) : message;
    }
    private void ensureDirectory() {
        try { Files.createDirectories(backupDirectory); }
        catch (IOException exception) { throw new ApiException(500, "无法创建数据库备份目录"); }
    }
    private String readCurrentBackupName() {
        Path marker = currentBackupMarker();
        try {
            if (!Files.isRegularFile(marker) || Files.isSymbolicLink(marker)) return "";
            String name = Files.readString(marker).trim();
            Path backup = resolveBackup(name);
            return Files.isRegularFile(backup) && !Files.isSymbolicLink(backup) ? name : "";
        } catch (Exception ignored) {
            return "";
        }
    }
    private void writeCurrentBackupName(String name) {
        Path marker = currentBackupMarker();
        Path temporary = null;
        try {
            temporary = Files.createTempFile(backupDirectory, ".current-backup-", ".tmp");
            Files.writeString(temporary, name + System.lineSeparator(), StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, marker, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            deleteQuietly(temporary);
            throw new ApiException(500, "无法记录当前数据库备份版本");
        }
    }
    private void clearCurrentBackupName() {
        deleteQuietly(currentBackupMarker());
    }
    private Path currentBackupMarker() {
        String database = currentDatabaseName();
        if (database.isBlank()) database = "umm_oa_h2";
        return backupDirectory.resolve(".current-backup-" + database);
    }
    private Path resolveBackup(String name) {
        if (name == null || !BACKUP_NAME.matcher(name).matches()) throw new ApiException(400, "无效的数据库备份名称");
        Path path = backupDirectory.resolve(name).normalize();
        if (!Objects.equals(path.getParent(), backupDirectory)) throw new ApiException(400, "无效的数据库备份路径");
        return path;
    }
    private void deleteQuietly(Path path) { if (path != null) try { Files.deleteIfExists(path); } catch (IOException ignored) { } }
}
