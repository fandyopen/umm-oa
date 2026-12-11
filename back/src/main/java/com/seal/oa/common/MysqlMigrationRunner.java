package com.seal.oa.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Profile("mysql")
@ConditionalOnProperty(prefix = "app.database", name = "migrations-enabled", havingValue = "true")
public class MysqlMigrationRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(MysqlMigrationRunner.class);
    private static final String LOCK_NAME = "umm_oa_schema_migrations";
    private static final Pattern MIGRATION_NAME = Pattern.compile("V([A-Za-z0-9._-]+)__([A-Za-z0-9._-]+)\\.sql");

    private final DataSource dataSource;
    private final PathMatchingResourcePatternResolver resources = new PathMatchingResourcePatternResolver();

    public MysqlMigrationRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Resource[] migrations = resources.getResources("classpath*:db/mysql/migrations/V*.sql");
        Arrays.sort(migrations, Comparator.comparing(Resource::getFilename));
        if (migrations.length == 0) return;

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            acquireLock(connection);
            try {
                createHistoryTable(connection);
                for (Resource migration : migrations) apply(connection, migration);
            } finally {
                releaseLock(connection);
            }
        }
    }

    private void apply(Connection connection, Resource resource) throws Exception {
        String filename = resource.getFilename();
        Matcher matcher = MIGRATION_NAME.matcher(filename == null ? "" : filename);
        if (!matcher.matches()) throw new IllegalStateException("Invalid MySQL migration filename: " + filename);
        String version = matcher.group(1);
        String sql = new String(resource.getContentAsByteArray(), StandardCharsets.UTF_8)
                .replace("\r\n", "\n").replace('\r', '\n');
        String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(sql.getBytes(StandardCharsets.UTF_8)));

        try (var query = connection.prepareStatement(
                "SELECT checksum FROM sys_schema_migration WHERE version = ?")) {
            query.setString(1, version);
            try (ResultSet result = query.executeQuery()) {
                if (result.next()) {
                    if (!checksum.equals(result.getString(1))) {
                        throw new IllegalStateException("Applied MySQL migration was modified: " + filename);
                    }
                    return;
                }
            }
        }

        log.info("Applying MySQL migration {}", filename);
        ScriptUtils.executeSqlScript(connection, resource);
        try (var insert = connection.prepareStatement(
                "INSERT INTO sys_schema_migration(version, script_name, checksum) VALUES (?, ?, ?)")) {
            insert.setString(1, version);
            insert.setString(2, filename);
            insert.setString(3, checksum);
            insert.executeUpdate();
        }
        log.info("Applied MySQL migration {}", filename);
    }

    private void createHistoryTable(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS sys_schema_migration (
                        version VARCHAR(64) NOT NULL PRIMARY KEY,
                        script_name VARCHAR(255) NOT NULL,
                        checksum CHAR(64) NOT NULL,
                        installed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        }
    }

    private void acquireLock(Connection connection) throws Exception {
        try (var statement = connection.prepareStatement("SELECT GET_LOCK(?, 30)")) {
            statement.setString(1, LOCK_NAME);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next() || result.getInt(1) != 1) {
                    throw new IllegalStateException("Could not acquire the MySQL migration lock");
                }
            }
        }
    }

    private void releaseLock(Connection connection) {
        try (var statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            statement.setString(1, LOCK_NAME);
            statement.execute();
        } catch (Exception exception) {
            log.warn("Could not release MySQL migration lock", exception);
        }
    }
}
