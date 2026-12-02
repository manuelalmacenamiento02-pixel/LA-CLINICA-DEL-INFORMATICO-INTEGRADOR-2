package com.clinicainformatica.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PrediagnosisServiceTests {
    private static final UUID ORDER_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final String MODEL = "openai/gpt-oss-120b";
    private static final PrediagnosisResult RESULT = new PrediagnosisResult(
        "Falla de encendido",
        "El equipo no enciende al pulsar el botón.",
        "MEDIA",
        List.of("Batería descargada"),
        List.of("Batería"),
        List.of("Verificar el adaptador de corriente"),
        List.of("Probar un adaptador compatible"),
        List.of("Multímetro"),
        List.of("Inspeccionar el cable"),
        List.of("Desconectar antes de abrir"),
        List.of("Requiere revisión física"));
    private static final String RESULT_JSON = """
        {"classification":"Falla de encendido",
         "description":"El equipo no enciende al pulsar el botón.",
         "suggestedPriority":"MEDIA",
         "possibleCauses":["Batería descargada"],
         "affectedComponents":["Batería"],
         "recommendedTests":["Verificar el adaptador de corriente"],
         "possibleSolutions":["Probar un adaptador compatible"],
         "requiredTools":["Multímetro"],
         "recommendations":["Inspeccionar el cable"],
         "precautions":["Desconectar antes de abrir"],
         "warnings":["Requiere revisión física"]}
        """;

    @Test
    void persistsProviderAndRedactsCustomerDataBeforeCallingAi() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TechnicalAttentionRepository repository = mock(TechnicalAttentionRepository.class);
        AiProviderGateway gateway = mock(AiProviderGateway.class);
        Map<String, Object> context = orderContext();
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(context));
        when(repository.reusablePrediagnosis(eq(ORDER_ID), anyString())).thenReturn(null);
        AiProviderGateway.Generation generation = new AiProviderGateway.Generation(
            "groq", MODEL, "respuesta-modelo", RESULT);
        when(gateway.generate(anyString(), any())).thenReturn(generation);
        when(jdbc.queryForObject(anyString(), eq(String.class), any(UUID.class)))
            .thenReturn("2026-12-02T10:00:00Z");
        PrediagnosisService service = service(jdbc, repository, gateway);

        Map<String, Object> response = service.generate(
            ORDER_ID, ACTOR_ID, Map.of("role", "ADMINISTRADOR"),
            "El equipo de Ana Pérez tiene contacto 555-123-4567 y correo ana@example.com",
            "Documento 12345678", false);

        assertEquals("groq", response.get("provider"));
        assertEquals(MODEL, response.get("model"));
        assertEquals(false, response.get("reused"));
        var inputCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(gateway).generate(inputCaptor.capture(), any());
        assertFalse(inputCaptor.getValue().contains("Ana Pérez"));
        assertFalse(inputCaptor.getValue().contains("555-123-4567"));
        assertFalse(inputCaptor.getValue().contains("12345678"));
        assertFalse(inputCaptor.getValue().contains("ana@example.com"));
        verify(jdbc).update(startsWith("INSERT INTO ai_prediagnoses"),
            any(UUID.class), eq(ORDER_ID), eq(ACTOR_ID), eq("groq"), eq(MODEL),
            anyString(), eq("respuesta-modelo"), anyString());
        verify(jdbc).update(contains("INSERT INTO monitoring_checks"),
            eq("Prediagnóstico generado con groq"));
    }

    @Test
    void reusesMatchingSuccessfulPrediagnosisWithoutCallingProvider() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TechnicalAttentionRepository repository = mock(TechnicalAttentionRepository.class);
        AiProviderGateway gateway = mock(AiProviderGateway.class);
        Map<String, Object> cached = new LinkedHashMap<>();
        cached.put("id", UUID.randomUUID().toString());
        cached.put("status", "GENERADO");
        cached.put("provider", "openrouter");
        cached.put("model", "llama/free");
        cached.put("originalResponse", RESULT_JSON);
        cached.put("resultJson", RESULT_JSON);
        cached.put("modifiedJson", null);
        cached.put("requestedAt", "2026-12-02T10:00:00Z");
        cached.put("completedAt", "2026-12-02T10:00:01Z");
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(orderContext()));
        when(repository.reusablePrediagnosis(eq(ORDER_ID), anyString())).thenReturn(cached);
        PrediagnosisService service = service(jdbc, repository, gateway);

        Map<String, Object> response = service.generate(
            ORDER_ID, ACTOR_ID, Map.of("role", "ADMINISTRADOR"), "", "", false);

        assertEquals("openrouter", response.get("provider"));
        assertEquals(true, response.get("reused"));
        assertNotNull(response.get("result"));
        verifyNoInteractions(gateway);
    }

    @Test
    void limitsRepeatedGenerationRequestsForTheSameOrder() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TechnicalAttentionRepository repository = mock(TechnicalAttentionRepository.class);
        AiProviderGateway gateway = mock(AiProviderGateway.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(orderContext()));
        when(repository.reusablePrediagnosis(eq(ORDER_ID), anyString())).thenReturn(null);
        when(repository.hasRecentPrediagnosisRequest(ORDER_ID, ACTOR_ID)).thenReturn(true);
        PrediagnosisService service = service(jdbc, repository, gateway);

        ApiException error = assertThrows(ApiException.class, () -> service.generate(
            ORDER_ID, ACTOR_ID, Map.of("role", "ADMINISTRADOR"), "", "", true));

        assertEquals("ai-rate-limited", error.code);
        verifyNoInteractions(gateway);
    }

    @Test
    void validatesPrediagnosisWhenRepositoryReturnsOrderIdAsUuid() {
        UUID prediagnosisId = UUID.randomUUID();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ClinicRepository clinicRepository = mock(ClinicRepository.class);
        TechnicalAttentionRepository repository = mock(TechnicalAttentionRepository.class);
        TechnicalAttentionService attentionService = mock(TechnicalAttentionService.class);
        AiProviderGateway gateway = mock(AiProviderGateway.class);
        Map<String, Object> prediagnosis = new LinkedHashMap<>();
        prediagnosis.put("orderId", ORDER_ID);
        prediagnosis.put("status", "GENERADO");
        when(repository.prediagnosis(prediagnosisId)).thenReturn(prediagnosis);
        when(clinicRepository.can("ADMINISTRADOR", "ai-prediagnosis")).thenReturn(true);
        when(repository.orderStatus(ORDER_ID)).thenReturn("EN_ATENCION");
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(prediagnosisId))).thenReturn(false);
        when(jdbc.queryForObject(contains("validated_at"), eq(String.class), eq(prediagnosisId)))
            .thenReturn("2026-12-02T11:55:00Z");
        PrediagnosisService service = new PrediagnosisService(jdbc, clinicRepository, repository,
            attentionService, gateway, new ObjectMapper(),
            Validation.buildDefaultValidatorFactory().getValidator());

        Map<String, Object> response = service.validate(prediagnosisId, ACTOR_ID,
            Map.of("role", "ADMINISTRADOR"),
            new PrediagnosisValidationDraft("ACEPTADO", null, ""));

        assertEquals("ACEPTADO", response.get("decision"));
        verify(jdbc).update(contains("INSERT INTO ai_validations"), any(UUID.class),
            eq(prediagnosisId), eq(ACTOR_ID), eq("ACEPTADO"), isNull(), eq(""));
        verify(clinicRepository).audit(eq(ACTOR_ID), eq("VALIDATE_PREDIAGNOSIS"), eq("ai_validations"),
            any(UUID.class), eq("SUCCESS"), eq("Prediagnóstico validado"));
    }

    private PrediagnosisService service(JdbcTemplate jdbc,
        TechnicalAttentionRepository repository, AiProviderGateway gateway) {
        return new PrediagnosisService(jdbc, mock(ClinicRepository.class), repository,
            mock(TechnicalAttentionService.class), gateway, new ObjectMapper(),
            Validation.buildDefaultValidatorFactory().getValidator());
    }

    private Map<String, Object> orderContext() {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("status", "EN_ATENCION");
        context.put("reportedProblem",
            "No inicia; Ana Pérez, DNI 12345678, teléfono 555-123-4567, ana@example.com");
        context.put("initialObservations", "");
        context.put("equipmentType", "Laptop");
        context.put("brand", "Marca");
        context.put("model", "Modelo");
        context.put("characteristics", "16 GB RAM");
        context.put("_clientName", "Ana Pérez");
        context.put("_clientDocument", "12345678");
        context.put("_clientPhone", "555-123-4567");
        context.put("_clientEmail", "ana@example.com");
        return context;
    }
}
