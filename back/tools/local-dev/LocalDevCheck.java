package local;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.net.URI;
import java.net.http.*;
import java.util.Map;
import java.util.UUID;

/** Runs the real login and settings endpoints on an isolated, disposable H2 database. */
public class LocalDevCheck {
    private static final HttpClient client = HttpClient.newHttpClient();
    private static final ObjectMapper json = new ObjectMapper();

    private static JsonNode request(String url, String method, Object body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assert response.headers().firstValue("X-UMM-Read-Only").isEmpty();
        return json.readTree(response.body());
    }

    public static void main(String[] args) throws Exception {
        String url = "jdbc:h2:mem:local_dev_check;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE";
        var source = new DriverManagerDataSource(url, "sa", "");
        try (var connection = source.getConnection()) {
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).populate(connection);
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO sys_config(config_name,config_key,config_value) VALUES('revision','sys.settings.revision','1')");
            jdbc.update("INSERT INTO sys_admin_identity(user_id,user_name,nick_name) VALUES(1,'manager','manager')");
            try (var ctx = LocalDevServer.start(source, url, 0)) {
                String base = "http://127.0.0.1:" + ctx.getWebServer().getPort();
                String password = UUID.randomUUID().toString();
                String hash = ctx.getBean(PasswordEncoder.class).encode(password);
                var change = Map.of("revision",1,"values",Map.of("siteName","Local save check"));
                for (String name : new String[]{"member", "manager"}) {
                    boolean admin = name.equals("manager");
                    jdbc.update("INSERT INTO sys_user(user_id,user_name,nick_name,password,login_enabled) VALUES (?,?,?,?,1)",
                            admin ? 1 : 2, name, name, hash);
                    var login = request(base+"/login", "POST", Map.of("username",name,"password",password), null);
                    assert login.path("code").asInt() == 200 : "Login failed";
                    var result = request(base+"/system/settings", "PUT", change, login.get("token").asText());
                    assert result.path("code").asInt() == (admin ? 200 : 403) : result.path("msg");
                }
                var read = request(base+"/system/settings/public", "GET", null, null);
                assert read.at("/data/siteName").asText().equals("Local save check");
                assert jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key='sys.settings.revision'", Integer.class) == 2;
                System.out.println("PASS: member denied, admin PUT saved, revision updated and public GET verified");
            }
        }
    }
}
