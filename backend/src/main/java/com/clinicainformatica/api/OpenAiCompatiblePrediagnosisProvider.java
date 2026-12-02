package com.clinicainformatica.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

final class OpenAiCompatiblePrediagnosisProvider implements PrediagnosisAiProvider {
    private final String name;
    private final String apiKey;
    private final String model;
    private final URI endpoint;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Duration timeout;
    private final int maxOutputTokens;

    OpenAiCompatiblePrediagnosisProvider(String name, String apiKey, String model,
        String baseUrl, ObjectMapper objectMapper, int timeoutMillis, int maxOutputTokens) {
        if (timeoutMillis < 1 || maxOutputTokens < 1) {
            throw new IllegalArgumentException("AI_TIMEOUT_MS y AI_MAX_OUTPUT_TOKENS deben ser mayores que cero.");
        }
        if (model.isBlank() || baseUrl.isBlank()) {
            throw new IllegalArgumentException("El modelo y la URL base de " + name + " son obligatorios.");
        }
        this.name = name;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model.trim();
        this.endpoint = URI.create(baseUrl.replaceAll("/+$", "") + "/chat/completions");
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(timeoutMillis))
            .build();
        this.objectMapper = objectMapper;
        this.timeout = Duration.ofMillis(timeoutMillis);
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean configured() {
        return !apiKey.isBlank();
    }

    @Override
    public Response complete(String technicalDataJson) {
        if (!configured()) {
            throw new AiProviderException(name, 0, false);
        }
        String requestBody = requestBody(technicalDataJson);
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();
            HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new AiProviderException(name, response.statusCode(),
                    response.statusCode() >= 500, responseErrorDetail(response.body()));
            }
            return parseResponse(response.body());
        } catch (IOException e) {
            throw new AiProviderException(name, e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiProviderException(name, e, false);
        }
    }

    private String requestBody(String technicalDataJson) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                "model", model,
                "messages", List.of(
                    Map.of("role", "system", "content", PrediagnosisPrompt.SYSTEM),
                    Map.of("role", "user", "content", "Datos técnicos JSON:\n" + technicalDataJson)),
                "max_completion_tokens", maxOutputTokens,
                "temperature", 0.2,
                "response_format", responseFormat()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo preparar la solicitud de prediagnóstico.", e);
        }
    }

    private Map<String, Object> responseFormat() {
        return Map.of("type", "json_object");
    }

    private Response parseResponse(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode choice = root.path("choices").path(0);
            String finishReason = choice.path("finish_reason").asText();
            if ("length".equals(finishReason) || "max_tokens".equals(finishReason)) {
                throw new AiProviderException(name, 0, false,
                    "La respuesta alcanzó el límite de tokens de salida.");
            }
            JsonNode content = choice.path("message").path("content");
            String text = content.isTextual() ? content.asText() : textFromParts(content);
            if (text.isBlank()) {
                throw new AiProviderException(name, 0, false, "El proveedor devolvió contenido vacío.");
            }
            String returnedModel = root.path("model").asText(model);
            return new Response(returnedModel.isBlank() ? model : returnedModel, text);
        } catch (JsonProcessingException e) {
            throw new AiProviderException(name, e, false);
        }
    }

    private String responseErrorDetail(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null) {
                return "";
            }
            JsonNode message = root.path("error").path("message");
            if (!message.isTextual()) {
                message = root.path("message");
            }
            if (!message.isTextual()) {
                return "";
            }
            String detail = message.asText().replace('\r', ' ').replace('\n', ' ').trim();
            detail = detail.replaceAll("(?i)bearer\\s+\\S+", "Bearer [redacted]");
            return detail.length() <= 240 ? detail : detail.substring(0, 240);
        } catch (JsonProcessingException e) {
            return "";
        }
    }

    private String textFromParts(JsonNode content) {
        if (!content.isArray()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : content) {
            JsonNode value = part.get("text");
            if (value != null && value.isTextual()) {
                text.append(value.asText());
            }
        }
        return text.toString();
    }

}
