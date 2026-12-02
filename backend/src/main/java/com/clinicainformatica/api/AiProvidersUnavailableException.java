package com.clinicainformatica.api;

final class AiProvidersUnavailableException extends RuntimeException {
    private final boolean noConfiguredProviders;
    private final String lastProvider;
    private final String lastModel;

    AiProvidersUnavailableException() {
        super("No hay proveedores de IA configurados.");
        this.noConfiguredProviders = true;
        this.lastProvider = "none";
        this.lastModel = "none";
    }

    AiProvidersUnavailableException(String lastProvider, String lastModel) {
        super("Los proveedores configurados no devolvieron un prediagnóstico válido.");
        this.noConfiguredProviders = false;
        this.lastProvider = lastProvider;
        this.lastModel = lastModel;
    }

    boolean noConfiguredProviders() {
        return noConfiguredProviders;
    }

    String lastProvider() {
        return lastProvider;
    }

    String lastModel() {
        return lastModel;
    }
}
