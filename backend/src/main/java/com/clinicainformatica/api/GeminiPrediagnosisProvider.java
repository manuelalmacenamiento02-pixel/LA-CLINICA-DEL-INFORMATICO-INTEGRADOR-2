package com.clinicainformatica.api;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.beans.factory.ObjectProvider;

final class GeminiPrediagnosisProvider implements PrediagnosisAiProvider {
    private final String apiKey;
    private final String model;
    private final int maxOutputTokens;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilders;

    GeminiPrediagnosisProvider(String apiKey, String model, int maxOutputTokens,
        ObjectProvider<ChatClient.Builder> chatClientBuilders) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
        this.chatClientBuilders = chatClientBuilders;
    }

    @Override
    public String name() {
        return "gemini";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean configured() {
        return !apiKey.isBlank() && chatClientBuilders.getIfAvailable() != null;
    }

    @Override
    public Response complete(String technicalDataJson) {
        ChatClient.Builder builder = chatClientBuilders.getIfAvailable();
        if (apiKey.isBlank() || builder == null) {
            throw new AiProviderException(name(), 0, false);
        }
        try {
            String content = builder.build().prompt()
                .system(PrediagnosisPrompt.SYSTEM)
                .user("Datos técnicos JSON:\n" + technicalDataJson)
                .options(GoogleGenAiChatOptions.builder()
                    .model(model)
                    .responseMimeType("application/json")
                    .maxOutputTokens(maxOutputTokens))
                .call()
                .content();
            return new Response(model, content);
        } catch (RuntimeException e) {
            throw new AiProviderException(name(), e, isRetryable(e));
        }
    }

    private boolean isRetryable(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String type = current.getClass().getSimpleName();
            if (type.contains("Timeout") || type.contains("IOException")
                || type.contains("ConnectException") || type.contains("ServerError")) {
                return true;
            }
        }
        return false;
    }
}
