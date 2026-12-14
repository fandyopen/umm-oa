package com.seal.oa.lowcode;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class LowCodeWorkflowServiceTest {
    @Test
    void historyTimestampAcceptsJdbcTimestampAndLocalDateTimeValues() {
        LocalDateTime value = LocalDateTime.of(2026, 12, 14, 18, 57, 29);
        Timestamp expected = Timestamp.valueOf(value);

        assertEquals(expected, LowCodeWorkflowService.timestamp(value));
        assertEquals(expected, LowCodeWorkflowService.timestamp(expected));
    }
}
