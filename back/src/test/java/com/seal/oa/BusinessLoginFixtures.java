package com.seal.oa;

import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Business tests create authenticated actors through SQL; login-policy tests opt out explicitly. */
@Component @Order(Integer.MAX_VALUE-1)
@ConditionalOnProperty(name="app.test.business-login-fixtures",havingValue="true",matchIfMissing=true)
public class BusinessLoginFixtures implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public BusinessLoginFixtures(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        Boolean memory=jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)c->c.getMetaData().getURL().startsWith("jdbc:h2:mem:"));
        if(!Boolean.TRUE.equals(memory))return;
        jdbc.update("UPDATE sys_user SET login_enabled=1");
        jdbc.execute("ALTER TABLE sys_user ALTER COLUMN login_enabled SET DEFAULT 1");
    }
}
