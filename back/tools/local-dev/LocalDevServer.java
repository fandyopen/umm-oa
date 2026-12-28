package local;

import com.seal.oa.UmmOaApplication;
import com.seal.oa.system.BusinessCleanupDataSource;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Standalone Mac launcher, deliberately outside src/main and the deployable JAR. */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@ComponentScan(basePackages = "com.seal.oa", excludeFilters = @ComponentScan.Filter(
        type = FilterType.ASSIGNABLE_TYPE, classes = UmmOaApplication.class))
public class LocalDevServer {
    public static void main(String[] args) throws Exception {
        var fields = new HashMap<String,String>();
        for (String line : Files.readAllLines(Path.of(".env.database.local"))) {
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            int split = line.indexOf('=');
            if (split < 1 || fields.put(line.substring(0, split), line.substring(split + 1)) != null)
                throw new IllegalArgumentException("数据库配置存在无效或重复的字段");
        }
        for (String key : List.of("DB_HOST","DB_PORT","DB_TARGET","DB_USERNAME","DB_TLS_SHA256"))
            if (fields.getOrDefault(key,"").isBlank())
                throw new IllegalArgumentException("请先填写 .env.database.local 中的 " + key);
        if (!fields.get("DB_TARGET").equals("dev"))
            throw new IllegalArgumentException("此本地启动器只允许连接 umm_oa_dev");
        String database = "umm_oa_dev";
        String host = fields.get("DB_HOST");
        int port = Integer.parseInt(fields.get("DB_PORT"));
        if (!host.matches("[a-zA-Z0-9.-]+") || port < 1 || port > 65535)
            throw new IllegalArgumentException("请检查数据库主机和端口");
        System.setProperty("local.mysql.fingerprint", fields.get("DB_TLS_SHA256"));
        var keychain = new ProcessBuilder("/usr/bin/security","find-generic-password","-w",
                "-s","local.ummoa.mysql." + database + "." + host,"-a",fields.get("DB_USERNAME")).start();
        String password = new String(keychain.getInputStream().readAllBytes(),StandardCharsets.UTF_8).stripTrailing();
        if (keychain.waitFor()!=0 || password.isEmpty()) throw new IllegalStateException("无法从登录钥匙串获取数据库凭据");
        String url = "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?sslMode=REQUIRED&socketFactory=local.PinnedMysqlSocket&allowMultiQueries=false&allowLoadLocalInfile=false"
                + "&serverTimezone=Asia/Shanghai&characterEncoding=utf8"
                + "&connectTimeout=8000&socketTimeout=30000&readOnlyPropagatesToServer=true";
        var source = new DriverManagerDataSource(url, fields.get("DB_USERNAME"), password) {
            @Override protected Connection getConnectionFromDriver(Properties props) throws SQLException {
                var c = super.getConnectionFromDriver(props);
                try {
                    verify(c, database);
                    return c;
                } catch (SQLException | RuntimeException failure) {
                    c.close();
                    throw failure;
                }
            }
        };
        var config = new HikariConfig();
        config.setDataSource(source);
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        var pool = new HikariDataSource(config);
        try (var c = pool.getConnection(); var s = c.createStatement()) {
            s.executeQuery("SELECT user_id FROM sys_user LIMIT 0").close();
        }
        System.out.println("已校验 MySQL 读写连接 " + database);
        start(pool, url, 8080);
    }

    static void verify(Connection c, String db) throws SQLException {
        try (var s = c.createStatement()) {
            try (var r = s.executeQuery("SELECT DATABASE(), @@session.transaction_read_only")) {
                if (!r.next() || !db.equals(r.getString(1)) || r.getInt(2) != 0 || c.isReadOnly())
                    throw new SQLException("未连接到指定开发库，或 MySQL 会话处于只读状态");
            }
        }
    }

    static AnnotationConfigServletWebServerApplicationContext start(DataSource pool, String url, int port) {
        // Refresh the web context directly. No SpringApplication runners, ApplicationReadyEvent
        // reconciliation, or @EnableScheduling from the regular application entry point.
        var ctx = new AnnotationConfigServletWebServerApplicationContext();
        var env = ctx.getEnvironment();
        env.setActiveProfiles("mysql");
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"), new ClassPathResource("application-mysql.yml"));
        env.getPropertySources().addLast(new PropertiesPropertySource("app", Objects.requireNonNull(yaml.getObject())));
        env.getPropertySources().addFirst(new MapPropertySource("localDev", Map.of(
                "server.address","127.0.0.1", "server.port",port,
                "spring.datasource.url",url, "spring.sql.init.mode","never",
                "app.database.bootstrap-enabled",false, "app.database.migrations-enabled",false,
                "app.jwt.secret",UUID.randomUUID().toString() + UUID.randomUUID())));
        ctx.registerBean("dataSource", DataSource.class, () -> pool);
        ctx.register(LocalDevServer.class);
        ctx.registerShutdownHook();
        ctx.refresh();
        ((BusinessCleanupDataSource.Visibility)ctx.getBean(DataSource.class)).enableCleanupVisibility();
        return ctx;
    }
}
