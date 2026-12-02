package com.clinicainformatica.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class PrediagnosisResponseParsingTests {
    private static final String VALID_RESULT = """
        {"classification":"Falla de encendido","description":"El equipo no enciende al pulsar el botón.",
         "suggestedPriority":"MEDIA",
         "possibleCauses":["Batería descargada"],
         "affectedComponents":["Batería"],
         "recommendedTests":["Verificar el adaptador de corriente"],
         "possibleSolutions":["Probar con un adaptador compatible"],
         "requiredTools":["Multímetro"],
         "recommendations":["Inspeccionar el cable de alimentación"],
         "precautions":["Desconectar el equipo antes de abrirlo"],
         "warnings":["No abrir el equipo conectado a la corriente"]}
        """;

    @Test
    void parsesJsonWrappedInMarkdownFence() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            PrediagnosisService service = service(validatorFactory.getValidator());

            PrediagnosisResult result = assertDoesNotThrow(
                () -> service.parseResponse("```json\n" + VALID_RESULT + "\n```"));

            assertEquals("Falla de encendido", result.classification());
            assertEquals("El equipo no enciende al pulsar el botón.", result.description());
            assertEquals("MEDIA", result.suggestedPriority());
            assertEquals(List.of("Batería descargada"), result.possibleCauses());
            assertEquals(List.of("Batería"), result.affectedComponents());
        }
    }

    @Test
    void acceptsSingleStringValuesForListFieldsWithoutInventingData() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            PrediagnosisService service = service(validatorFactory.getValidator());
            String resultWithSingleValues = VALID_RESULT
                .replace("[\"Batería descargada\"]", "\"Batería descargada\"")
                .replace("[\"Batería\"]", "\"Batería\"");

            PrediagnosisResult result = service.parseResponse(resultWithSingleValues);

            assertEquals(List.of("Batería descargada"), result.possibleCauses());
            assertEquals(List.of("Batería"), result.affectedComponents());
        }
    }

    @Test
    void stillRejectsResponsesThatDoNotMeetThePrediagnosisContract() {
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            PrediagnosisService service = service(validatorFactory.getValidator());

            assertThrows(IllegalArgumentException.class,
                () -> service.parseResponse("""
                    {"classification":"","description":"","suggestedPriority":"URGENTE",
                     "possibleCauses":[],"recommendedTests":[],
                     "affectedComponents":[],"possibleSolutions":[],"requiredTools":[],
                     "recommendations":[],"precautions":[],"warnings":[]}
                    """));
        }
    }

    @SuppressWarnings("unchecked")
    private PrediagnosisService service(jakarta.validation.Validator validator) {
        return new PrediagnosisService(
            mock(JdbcTemplate.class),
            mock(ClinicRepository.class),
            mock(TechnicalAttentionRepository.class),
            mock(TechnicalAttentionService.class),
            mock(AiProviderGateway.class),
            new ObjectMapper(),
            validator);
    }
}
