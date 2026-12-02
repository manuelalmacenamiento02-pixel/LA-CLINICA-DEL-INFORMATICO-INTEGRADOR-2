package com.clinicainformatica.api;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AiProviderGatewayTests {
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
    private static final Function<String, PrediagnosisResult> PARSER = response -> {
        if (!"válido".equals(response)) {
            throw new IllegalArgumentException("JSON inválido");
        }
        return RESULT;
    };

    @Test
    void fallsBackFromGroqRateLimitToGemini() {
        List<String> calls = new ArrayList<>();
        AiProviderGateway gateway = new AiProviderGateway(List.of(
            provider("groq", true, calls, () -> {
                throw new AiProviderException("groq", 429, false);
            }),
            provider("gemini", true, calls,
                () -> new PrediagnosisAiProvider.Response("gemini-3.8-flash", "válido")),
            provider("openrouter", true, calls,
                () -> new PrediagnosisAiProvider.Response("openrouter/free", "válido"))),
            "groq", true);

        AiProviderGateway.Generation result = gateway.generate("{}", PARSER);

        assertEquals("gemini", result.provider());
        assertEquals("gemini-3.8-flash", result.model());
        assertEquals(List.of("groq", "gemini"), calls);
    }

    @Test
    void retriesTransientServerFailureOnceBeforeFallingBack() {
        List<String> calls = new ArrayList<>();
        AiProviderGateway gateway = new AiProviderGateway(List.of(
            provider("groq", true, calls, () -> {
                throw new AiProviderException("groq", 503, true);
            }),
            provider("gemini", true, calls,
                () -> new PrediagnosisAiProvider.Response("gemini-3.8-flash", "válido"))),
            "groq", true);

        assertEquals("gemini", gateway.generate("{}", PARSER).provider());
        assertEquals(List.of("groq", "groq", "gemini"), calls);
    }

    @Test
    void fallsBackToOpenRouterWhenGeminiFails() {
        List<String> calls = new ArrayList<>();
        AiProviderGateway gateway = new AiProviderGateway(List.of(
            provider("groq", true, calls,
                () -> new PrediagnosisAiProvider.Response("openai/gpt-oss-120b", "inválido")),
            provider("gemini", true, calls, () -> {
                throw new AiProviderException("gemini", 503, false);
            }),
            provider("openrouter", true, calls,
                () -> new PrediagnosisAiProvider.Response("llama/free", "válido"))),
            "groq", true);

        AiProviderGateway.Generation result = gateway.generate("{}", PARSER);

        assertEquals("openrouter", result.provider());
        assertEquals("llama/free", result.model());
        assertEquals(List.of("groq", "gemini", "openrouter"), calls);
    }

    @Test
    void skipsProvidersWithoutKeysAndReportsWhenNoneAreConfigured() {
        List<String> calls = new ArrayList<>();
        AiProviderGateway withOpenRouter = new AiProviderGateway(List.of(
            provider("groq", false, calls, () -> null),
            provider("gemini", false, calls, () -> null),
            provider("openrouter", true, calls,
                () -> new PrediagnosisAiProvider.Response("openrouter/free", "válido"))),
            "groq", true);

        assertEquals("openrouter", withOpenRouter.generate("{}", PARSER).provider());
        assertEquals(List.of("openrouter"), calls);

        AiProviderGateway withoutProviders = new AiProviderGateway(List.of(
            provider("groq", false, calls, () -> null),
            provider("gemini", false, calls, () -> null),
            provider("openrouter", false, calls, () -> null)),
            "groq", true);
        AiProvidersUnavailableException error = assertThrows(
            AiProvidersUnavailableException.class,
            () -> withoutProviders.generate("{}", PARSER));
        assertTrue(error.noConfiguredProviders());
    }

    @Test
    void doesNotCallFallbackProvidersWhenFallbackIsDisabled() {
        List<String> calls = new ArrayList<>();
        AiProviderGateway gateway = new AiProviderGateway(List.of(
            provider("groq", true, calls, () -> {
                throw new AiProviderException("groq", 429, false);
            }),
            provider("gemini", true, calls,
                () -> new PrediagnosisAiProvider.Response("gemini-3.8-flash", "válido"))),
            "groq", false);

        assertThrows(AiProvidersUnavailableException.class, () -> gateway.generate("{}", PARSER));
        assertEquals(List.of("groq"), calls);
    }

    private PrediagnosisAiProvider provider(String name, boolean configured,
        List<String> calls, ResponseFactory responseFactory) {
        return new PrediagnosisAiProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String model() {
                return name + "-model";
            }

            @Override
            public boolean configured() {
                return configured;
            }

            @Override
            public Response complete(String technicalDataJson) {
                calls.add(name);
                return responseFactory.get();
            }
        };
    }

    @FunctionalInterface
    private interface ResponseFactory {
        PrediagnosisAiProvider.Response get();
    }
}
