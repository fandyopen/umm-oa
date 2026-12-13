package com.seal.oa.system;

import com.seal.oa.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:fixed_templates_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1")
@Transactional
class FixedTemplateIntegrationTest {
    @Autowired FixedTemplateController controller;

    @Test void backendTemplateRoutesAreRetired() {
        assertEquals(410, assertThrows(ApiException.class, controller::deprecatedTemplateRoute).code());
    }
}
