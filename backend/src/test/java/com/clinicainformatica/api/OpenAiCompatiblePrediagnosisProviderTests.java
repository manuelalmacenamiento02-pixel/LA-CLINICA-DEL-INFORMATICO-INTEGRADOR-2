package com.clinicainformatica.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OpenAiCompatiblePrediagnosisProviderTests {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendsGroqChatRequestWithTokenLimitAndReadsReturnedModel() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/openai/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            assertEquals("Bearer test-key", exchange.getRequestHeaders().getFirst("Authorization"));
            var request = objectMapper.readTree(exchange.getRequestBody());
            assertEquals("openai/gpt-oss-120b", request.path("model").asText());
            assertEquals(1200, request.path("max_completion_tokens").asInt());
            assertEquals("json_object", request.path("response_format").path("type").asText());
            byte[] body = """
                {"model":"openai/gpt-oss-120b","choices":[{"message":{"content":"válido"}}]}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var provider = new OpenAiCompatiblePrediagnosisProvider(
                "groq", "test-key", "openai/gpt-oss-120b",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/openai/v1",
                objectMapper, 2000, 1200);

            PrediagnosisAiProvider.Response response = provider.complete("{}");

            assertEquals("openai/gpt-oss-120b", response.model());
            assertEquals("válido", response.content());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void extractsProviderBadRequestReason() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] body = """
                {"error":{"message":"Unsupported parameter: response_format"}}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(400, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var provider = new OpenAiCompatiblePrediagnosisProvider(
                "openrouter", "test-key", "openrouter/free",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                objectMapper, 2000, 1200);

            AiProviderException error = assertThrows(
                AiProviderException.class, () -> provider.complete("{}"));

            assertEquals(400, error.statusCode());
            assertEquals("Unsupported parameter: response_format", error.detail());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void identifiesResponsesCutOffByTheOutputTokenLimit() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] body = """
                {"choices":[{"finish_reason":"length","message":{"content":"{\\"description\\":\\"incompleto"}}]}
                """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var provider = new OpenAiCompatiblePrediagnosisProvider(
                "openrouter", "test-key", "openrouter/free",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                objectMapper, 2000, 1200);

            AiProviderException error = assertThrows(
                AiProviderException.class, () -> provider.complete("{}"));

            assertEquals("La respuesta alcanzó el límite de tokens de salida.", error.detail());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void doesNotRetryRateLimitResponse() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        try {
            var provider = new OpenAiCompatiblePrediagnosisProvider(
                "openrouter", "test-key", "openrouter/free",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                objectMapper, 2000, 1200);

            AiProviderException error = assertThrows(
                AiProviderException.class, () -> provider.complete("{}"));

            assertEquals(429, error.statusCode());
            assertFalse(error.retryable());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
