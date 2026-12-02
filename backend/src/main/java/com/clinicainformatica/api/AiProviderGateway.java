package com.clinicainformatica.api;

import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class AiProviderGateway {
    private static final Logger logger = LoggerFactory.getLogger(AiProviderGateway.class);
    private static final List<String> DEFAULT_ORDER = List.of("groq", "gemini", "openrouter");
    private static final int MAX_ATTEMPTS_PER_PROVIDER = 2;
    private static final int RETRY_DELAY_MILLIS = 250;
    private final List<PrediagnosisAiProvider> providers;
    private final String primaryProvider;
    private final boolean fallbackEnabled;

    AiProviderGateway(List<PrediagnosisAiProvider> providers,
        @Value("${clinica.ai.provider:groq}") String primaryProvider,
        @Value("${clinica.ai.fallback-enabled:true}") boolean fallbackEnabled) {
        this.providers = providers;
        this.primaryProvider = primaryProvider.trim().toLowerCase();
        this.fallbackEnabled = fallbackEnabled;
        if (!DEFAULT_ORDER.contains(this.primaryProvider)) {
            throw new IllegalArgumentException("AI_PROVIDER debe ser groq, gemini u openrouter.");
        }
    }

    Generation generate(String technicalDataJson, Function<String, PrediagnosisResult> parser) {
        List<PrediagnosisAiProvider> candidates = orderedConfiguredProviders();
        if (candidates.isEmpty()) {
            throw new AiProvidersUnavailableException();
        }
        String lastProvider = "none";
        String lastModel = "none";
        for (PrediagnosisAiProvider provider : candidates) {
            lastProvider = provider.name();
            lastModel = provider.model();
            try {
                PrediagnosisAiProvider.Response response = completeWithRetry(
                    provider, technicalDataJson);
                if (response == null || response.content() == null || response.content().isBlank()) {
                    throw new IllegalArgumentException("El proveedor devolvió una respuesta vacía.");
                }
                PrediagnosisResult result = parser.apply(response.content());
                String model = response.model() == null || response.model().isBlank()
                    ? provider.model()
                    : response.model();
                return new Generation(provider.name(), model, response.content(), result);
            } catch (RuntimeException e) {
                Throwable cause = rootCause(e);
                if (e instanceof AiProviderException providerException) {
                    logger.warn("Prediagnosis provider {} failed (status={}, cause={}, detail={})",
                        provider.name(), providerException.statusCode(),
                        cause.getClass().getSimpleName(), diagnosticDetail(providerException, cause));
                } else {
                    logger.warn("Prediagnosis provider {} returned an invalid response (cause={}, detail={})",
                        provider.name(), cause.getClass().getSimpleName(), diagnosticDetail(null, cause));
                }
            }
        }
        throw new AiProvidersUnavailableException(lastProvider, lastModel);
    }

    private PrediagnosisAiProvider.Response completeWithRetry(
        PrediagnosisAiProvider provider, String technicalDataJson) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS_PER_PROVIDER; attempt++) {
            try {
                return provider.complete(technicalDataJson);
            } catch (AiProviderException e) {
                if (!e.retryable() || attempt == MAX_ATTEMPTS_PER_PROVIDER) {
                    throw e;
                }
                pauseBeforeRetry();
            }
        }
        throw new AiProviderException(provider.name(), 0, false);
    }

    private List<PrediagnosisAiProvider> orderedConfiguredProviders() {
        Map<String, PrediagnosisAiProvider> configured = providers.stream()
            .filter(PrediagnosisAiProvider::configured)
            .collect(java.util.stream.Collectors.toMap(
                provider -> provider.name().toLowerCase(), Function.identity(), (first, ignored) -> first));
        List<String> order = new ArrayList<>();
        order.add(primaryProvider);
        if (fallbackEnabled) {
            DEFAULT_ORDER.stream()
                .filter(name -> !name.equals(primaryProvider))
                .forEach(order::add);
        }
        return order.stream()
            .map(configured::get)
            .filter(java.util.Objects::nonNull)
            .toList();
    }

    private Throwable rootCause(Throwable error) {
        Throwable result = error;
        while (result.getCause() != null && result.getCause() != result) {
            result = result.getCause();
        }
        return result;
    }

    private String diagnosticDetail(AiProviderException providerException, Throwable cause) {
        String detail = providerException == null ? "" : providerException.detail();
        if (detail.isBlank() && cause instanceof JsonMappingException mappingException) {
            detail = "JSON no coincide con el contrato en " + mappingException.getPathReference();
        } else if (detail.isBlank() && cause instanceof IOException && cause.getMessage() != null) {
            detail = cause.getMessage();
        }
        detail = detail.replace('\r', ' ').replace('\n', ' ').trim();
        return detail.length() <= 240 ? detail : detail.substring(0, 240);
    }

    private void pauseBeforeRetry() {
        try {
            Thread.sleep(RETRY_DELAY_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiProviderException("ai", e, false);
        }
    }

    record Generation(String provider, String model, String originalResponse,
        PrediagnosisResult result) {}
}
