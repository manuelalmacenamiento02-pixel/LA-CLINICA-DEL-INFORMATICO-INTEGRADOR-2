package com.clinicainformatica.api;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SprintSixMonitoringTests {
    @Test
    void reportsAiOperationalAfterSuccessfulGroqGeneration() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(jdbc.queryForList(contains("FROM monitoring_checks"))).thenReturn(List.of(Map.of(
            "status", "OK",
            "message", "Prediagnóstico generado con groq",
            "checkedAt", "2026-12-02T18:00:00Z")));
        when(jdbc.queryForList(contains("FROM system_events"))).thenReturn(List.of());

        Map<String, Object> response = new SprintSixService(jdbc).monitor(true);
        Map<?, ?> ai = (Map<?, ?>) response.get("ai");

        assertEquals("OK", ai.get("status"));
        assertEquals(true, ai.get("configured"));
        assertEquals(true, ai.get("verified"));
        assertTrue(ai.get("message").toString().contains("groq"));
    }

    @Test
    void marksAiUnavailableWhenTheLatestGenerationFailed() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(jdbc.queryForList(contains("FROM monitoring_checks"))).thenReturn(List.of(Map.of(
            "status", "ERROR",
            "message", "No se obtuvo una respuesta de los proveedores",
            "checkedAt", "2026-12-02T18:00:00Z")));
        when(jdbc.queryForList(contains("FROM system_events"))).thenReturn(List.of());

        Map<String, Object> response = new SprintSixService(jdbc).monitor(true);
        Map<?, ?> ai = (Map<?, ?>) response.get("ai");

        assertEquals("ERROR", ai.get("status"));
        assertTrue(ai.get("message").toString().contains("no se completó"));
    }

    @Test
    void considersGroqKeyWhenDeterminingWhetherAiIsConfigured() {
        SprintSixService service = mock(SprintSixService.class);
        SprintSixController controller = new SprintSixController(
            service, mock(BackupService.class), "groq-key", "", "");

        controller.monitoring();

        verify(service).monitor(true);
    }
}
