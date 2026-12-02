package com.clinicainformatica.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PrediagnosisAiConfiguration {
    @Bean
    PrediagnosisAiProvider groqPrediagnosisProvider(
        ObjectMapper objectMapper,
        @Value("${GROQ_API_KEY:}") String apiKey,
        @Value("${GROQ_MODEL:openai/gpt-oss-120b}") String model,
        @Value("${GROQ_BASE_URL:https://api.groq.com/openai/v1}") String baseUrl,
        @Value("${AI_TIMEOUT_MS:15000}") int timeoutMillis,
        @Value("${AI_MAX_OUTPUT_TOKENS:1600}") int maxOutputTokens) {
        return new OpenAiCompatiblePrediagnosisProvider(
            "groq", apiKey, model, baseUrl, objectMapper, timeoutMillis, maxOutputTokens);
    }

    @Bean
    PrediagnosisAiProvider openRouterPrediagnosisProvider(
        ObjectMapper objectMapper,
        @Value("${OPENROUTER_API_KEY:}") String apiKey,
        @Value("${OPENROUTER_MODEL:openrouter/free}") String model,
        @Value("${OPENROUTER_BASE_URL:https://openrouter.ai/api/v1}") String baseUrl,
        @Value("${AI_TIMEOUT_MS:15000}") int timeoutMillis,
        @Value("${AI_MAX_OUTPUT_TOKENS:1600}") int maxOutputTokens) {
        return new OpenAiCompatiblePrediagnosisProvider(
            "openrouter", apiKey, model, baseUrl, objectMapper, timeoutMillis, maxOutputTokens);
    }

    @Bean
    PrediagnosisAiProvider geminiPrediagnosisProvider(
        ObjectProvider<ChatClient.Builder> chatClientBuilders,
        @Value("${GEMINI_API_KEY:}") String apiKey,
        @Value("${spring.ai.google.genai.chat.options.model:gemini-3.8-flash}") String model,
        @Value("${AI_MAX_OUTPUT_TOKENS:1600}") int maxOutputTokens) {
        return new GeminiPrediagnosisProvider(apiKey, model, maxOutputTokens, chatClientBuilders);
    }
}
