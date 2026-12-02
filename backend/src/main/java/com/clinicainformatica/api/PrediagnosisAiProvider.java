package com.clinicainformatica.api;

interface PrediagnosisAiProvider {
    String name();
    String model();
    boolean configured();
    Response complete(String technicalDataJson);

    record Response(String model, String content) {}
}
