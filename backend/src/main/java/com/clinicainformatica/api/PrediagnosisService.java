package com.clinicainformatica.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PrediagnosisService {
    private static final java.util.regex.Pattern EMAIL =
        java.util.regex.Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final java.util.regex.Pattern LONG_NUMBER =
        java.util.regex.Pattern.compile("(?<!\\d)(?:\\+?\\d[\\d ().-]{5,}\\d)(?!\\d)");
    private final JdbcTemplate jdbc;
    private final ClinicRepository clinicRepository;
    private final TechnicalAttentionRepository repository;
    private final TechnicalAttentionService attentionService;
    private final AiProviderGateway aiProviders;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final Set<String> inFlightPrediagnoses = ConcurrentHashMap.newKeySet();

    public PrediagnosisService(JdbcTemplate jdbc, ClinicRepository clinicRepository,
        TechnicalAttentionRepository repository,
        TechnicalAttentionService attentionService, AiProviderGateway aiProviders,
        ObjectMapper objectMapper, Validator validator) {
        this.jdbc = jdbc;
        this.clinicRepository = clinicRepository;
        this.repository = repository;
        this.attentionService = attentionService;
        this.aiProviders = aiProviders;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    public List<Map<String, Object>> list(UUID orderId, Map<String, Object> actor) {
        attentionService.requireCanAttend(orderId, actor);
        List<Map<String, Object>> items = repository.prediagnoses(orderId);
        for (Map<String, Object> item : items) {
            item.put("result", parseStoredResult(item.remove("resultJson")));
            item.put("modifiedResult", parseStoredResult(item.remove("modifiedJson")));
        }
        return items;
    }

    public Map<String, Object> generate(UUID orderId, UUID actorId, Map<String, Object> actor,
        String additionalSymptoms, String observations, boolean forceNew) {
        attentionService.requireCanAttend(orderId, actor);
        Map<String, Object> context = orderContext(orderId);
        if ("FINALIZADA".equals(context.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "order-finalized",
                "No se puede generar un prediagnóstico para una orden finalizada.");
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("equipmentType", redactPersonalData(context.get("equipmentType"), context));
        input.put("brand", redactPersonalData(context.get("brand"), context));
        input.put("model", redactPersonalData(context.get("model"), context));
        input.put("technicalCharacteristics", redactPersonalData(context.get("characteristics"), context));
        input.put("reportedProblem", redactPersonalData(context.get("reportedProblem"), context));
        input.put("initialObservations", redactPersonalData(context.get("initialObservations"), context));
        input.put("additionalSymptoms", redactPersonalData(additionalSymptoms, context));
        input.put("observations", redactPersonalData(observations, context));
        String inputJson = writeJson(input);

        if (!forceNew) {
            Map<String, Object> existing = repository.reusablePrediagnosis(orderId, inputJson);
            if (existing != null) {
                existing.put("result", parseStoredResult(existing.remove("resultJson")));
                existing.put("modifiedResult", parseStoredResult(existing.remove("modifiedJson")));
                existing.put("reused", true);
                clinicRepository.audit(actorId, "GENERATE_PREDIAGNOSIS", "ai_prediagnoses",
                    UUID.fromString((String) existing.get("id")), "SUCCESS",
                    "Se reutilizó un prediagnóstico con los mismos datos técnicos");
                return existing;
            }
        }

        if (repository.hasRecentPrediagnosisRequest(orderId, actorId)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai-rate-limited",
                "Espera unos segundos antes de solicitar otro prediagnóstico para esta orden.");
        }

        String requestKey = orderId + ":" + inputJson;
        if (!inFlightPrediagnoses.add(requestKey)) {
            throw new ApiException(HttpStatus.CONFLICT, "ai-request-in-progress",
                "Ya se está generando un prediagnóstico para estos mismos datos. Espera a que termine.");
        }

        try {
            AiProviderGateway.Generation generated;
            try {
                generated = aiProviders.generate(inputJson, this::parseResponse);
            } catch (AiProvidersUnavailableException e) {
                String error = e.noConfiguredProviders()
                    ? "No hay claves API configuradas para los proveedores de IA."
                    : "Los proveedores configurados no devolvieron un prediagnóstico válido.";
                UUID failedId = saveFailure(orderId, actorId, inputJson,
                    e.lastProvider(), e.lastModel(), error);
                jdbc.update("""
                    INSERT INTO monitoring_checks(component,status,message)
                    VALUES ('ai','ERROR','No se obtuvo una respuesta de los proveedores')
                    """);
                clinicRepository.audit(actorId, "GENERATE_PREDIAGNOSIS", "ai_prediagnoses",
                    failedId, "FAILED", "Falló la generación del prediagnóstico");
                String code = e.noConfiguredProviders() ? "ai-not-configured" : "ai-generation-failed";
                String message = e.noConfiguredProviders()
                    ? "El prediagnóstico con IA no está configurado. Puedes continuar con el diagnóstico manual."
                    : "No se obtuvo un prediagnóstico válido de los proveedores configurados. Puedes continuar con el diagnóstico manual o volver a intentarlo.";
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, code, message);
            }
            String id = saveSuccess(orderId, actorId, inputJson, generated, generated.result());
            jdbc.update("""
                INSERT INTO monitoring_checks(component,status,message)
                VALUES ('ai', 'OK', ?)
                """,
                "Prediagnóstico generado con " + generated.provider());
            clinicRepository.audit(actorId, "GENERATE_PREDIAGNOSIS", "ai_prediagnoses",
                UUID.fromString(id), "SUCCESS", "Prediagnóstico generado");
            Map<String, Object> result = generatedMap(id, "GENERADO", generated.provider(),
                generated.model(), generated.originalResponse(), generated.result());
            result.put("requestedAt", jdbc.queryForObject(
                "SELECT requested_at::text FROM ai_prediagnoses WHERE id=?",
                String.class, UUID.fromString(id)));
            result.put("completedAt", jdbc.queryForObject(
                "SELECT completed_at::text FROM ai_prediagnoses WHERE id=?",
                String.class, UUID.fromString(id)));
            result.put("reused", false);
            return result;
        } finally {
            inFlightPrediagnoses.remove(requestKey);
        }
    }

    public Map<String, Object> validate(UUID prediagnosisId, UUID actorId,
        Map<String, Object> actor, PrediagnosisValidationDraft draft) {
        Map<String, Object> prediagnosis = repository.prediagnosis(prediagnosisId);
        if (prediagnosis == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not-found", "No se encontró el prediagnóstico.");
        }
        UUID orderId = asUuid(prediagnosis.get("orderId"));
        if (!clinicRepository.can((String) actor.get("role"), "ai-prediagnosis")) {
            throw new ApiException(HttpStatus.FORBIDDEN, "forbidden",
                "No tienes permiso para validar recomendaciones de IA.");
        }
        attentionService.requireCanAttend(orderId, actor);
        if ("FINALIZADA".equals(repository.orderStatus(orderId))) {
            throw new ApiException(HttpStatus.CONFLICT, "order-finalized",
                "No se puede validar un prediagnóstico de una orden finalizada.");
        }
        String decision = draft.decision();
        if ("ERROR".equals(prediagnosis.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "ai-result-unavailable",
                "No se puede validar un prediagnóstico que no se generó correctamente.");
        }
        if (jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ai_validations WHERE prediagnosis_id=?)",
            Boolean.class, prediagnosisId)) {
            throw new ApiException(HttpStatus.CONFLICT, "ai-already-validated",
                "Este prediagnóstico ya fue revisado.");
        }
        if ("DESCARTADO".equals(decision) && draft.observations().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "discard-reason-required",
                "Indica brevemente por qué descartas el prediagnóstico.");
        }
        String modifiedJson = null;
        if ("MODIFICADO".equals(decision)) {
            if (draft.modifiedResult() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "modified-result-required",
                    "Completa la versión modificada del prediagnóstico.");
            }
            validate(draft.modifiedResult());
            modifiedJson = writeJson(draft.modifiedResult());
        } else if (draft.modifiedResult() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-data",
                "Solo una decisión MODIFICADO debe incluir conclusiones editadas.");
        }
        UUID validationId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO ai_validations(id,prediagnosis_id,technician_id,decision,final_diagnosis,
              modified_data,observations)
            VALUES (?,?,?,?,NULL,?::jsonb,?)
            """, validationId, prediagnosisId, actorId, decision, modifiedJson,
            draft.observations().trim());
        clinicRepository.audit(actorId,"VALIDATE_PREDIAGNOSIS","ai_validations",
            validationId,"SUCCESS","Prediagnóstico validado");
        return Map.of("id", prediagnosisId.toString(), "decision", decision,
            "validatedAt", jdbc.queryForObject(
                "SELECT validated_at::text FROM ai_validations WHERE prediagnosis_id=?",
                String.class, prediagnosisId));
    }

    public Map<String, Object> validateRequest(UUID id, UUID actorId,
        Map<String, Object> actor, PrediagnosisValidationDraft draft) {
        validate(id, actorId, actor, draft);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id.toString());
        result.put("decision", draft.decision());
        result.put("modifiedResult", draft.modifiedResult());
        result.put("observations", draft.observations());
        result.put("validatedAt", jdbc.queryForObject(
            "SELECT validated_at::text FROM ai_validations WHERE prediagnosis_id=?",
            String.class, id));
        return result;
    }

    private Map<String, Object> orderContext(UUID orderId) {
        var rows = jdbc.queryForList("""
            SELECT so.status_code AS status,so.reported_problem AS "reportedProblem",
              so.intake_condition AS "initialObservations",equipment.type AS "equipmentType",
              equipment.brand,equipment.model,equipment.characteristics,
              btrim(client.first_name || ' ' || client.last_name) AS "_clientName",
              client.first_name AS "_clientFirstName",client.last_name AS "_clientLastName",
              client.document_number AS "_clientDocument",client.phone AS "_clientPhone",
              client.email AS "_clientEmail"
            FROM service_orders so JOIN equipment ON equipment.id=so.equipment_id
            JOIN clients client ON client.id=so.client_id
            WHERE so.id=?
            """, orderId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not-found", "No se encontró la orden.");
        }
        return rows.getFirst();
    }

    private void validate(PrediagnosisResult result) {
        var violations = validator.validate(result);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("La respuesta no cumple el formato requerido.");
        }
    }

    PrediagnosisResult parseResponse(String response) {
        String json = response.trim();
        if (json.startsWith("```")) {
            int contentStart = json.indexOf('\n');
            int closingFence = json.lastIndexOf("```");
            if (contentStart < 0 || closingFence <= contentStart) {
                throw new IllegalArgumentException("La respuesta del proveedor no contiene JSON válido.");
            }
            json = json.substring(contentStart + 1, closingFence).trim();
        }
        try {
            PrediagnosisResult result = objectMapper.readerFor(PrediagnosisResult.class)
                .with(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                .readValue(json);
            if (result == null) {
                throw new IllegalArgumentException("La respuesta del proveedor no contiene un objeto JSON.");
            }
            validate(result);
            return result;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("La respuesta del proveedor no contiene JSON válido.", e);
        }
    }

    private String saveSuccess(UUID orderId, UUID actorId, String inputJson,
        AiProviderGateway.Generation generated, PrediagnosisResult result) {
        String resultJson = writeJson(result);
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO ai_prediagnoses(id,order_id,requested_by,provider,model,input_data,
              generated_diagnosis,result_data,status,completed_at)
            VALUES (?,?,?,?,?,?::jsonb,?,?::jsonb,'GENERADO',now())
            """, id, orderId, actorId, generated.provider(), generated.model(), inputJson,
            generated.originalResponse(), resultJson);
        return id.toString();
    }

    private UUID saveFailure(UUID orderId, UUID actorId, String inputJson,
        String provider, String model, String message) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO ai_prediagnoses(id,order_id,requested_by,provider,model,input_data,status,
              error_message,completed_at)
            VALUES (?,?,?,?,?,?::jsonb,'ERROR',?,now())
            """, id, orderId, actorId, provider, model, inputJson, message);
        return id;
    }

    private Map<String, Object> generatedMap(String id, String status, String provider,
        String model, String originalResponse, PrediagnosisResult result) {
        Map<String, Object> generated = new LinkedHashMap<>();
        generated.put("id", id);
        generated.put("status", status);
        generated.put("provider", provider);
        generated.put("model", model);
        generated.put("result", result);
        generated.put("originalResponse", originalResponse);
        generated.put("validationStatus", null);
        generated.put("modifiedResult", null);
        generated.put("validationObservations", null);
        generated.put("validatedAt", null);
        generated.put("validatedBy", null);
        return generated;
    }

    private JsonNode parseStoredResult(Object value) {
        JsonNode parsed = parseJson(value);
        if (!(parsed instanceof ObjectNode result)) {
            return parsed;
        }
        if (!result.hasNonNull("description")) {
            result.put("description", "Sin descripción detallada en este registro histórico.");
        }
        for (String field : List.of("affectedComponents", "possibleSolutions", "requiredTools")) {
            if (!result.hasNonNull(field)) {
                result.set(field, objectMapper.createArrayNode());
            }
        }
        if (!result.hasNonNull("precautions")) {
            JsonNode warnings = result.get("warnings");
            result.set("precautions", warnings == null
                ? objectMapper.createArrayNode()
                : warnings.deepCopy());
        }
        return result;
    }

    private String redactPersonalData(Object value, Map<String, Object> context) {
        if (value == null) {
            return "";
        }
        String sanitized = EMAIL.matcher(value.toString()).replaceAll("[dato personal omitido]");
        sanitized = LONG_NUMBER.matcher(sanitized).replaceAll("[dato personal omitido]");
        for (String field : List.of("_clientName", "_clientFirstName", "_clientLastName",
            "_clientDocument", "_clientPhone", "_clientEmail")) {
            Object personalData = context.get(field);
            if (personalData != null && !personalData.toString().isBlank()) {
                String token = java.util.regex.Pattern.quote(personalData.toString().trim());
                sanitized = sanitized.replaceAll(
                    "(?iu)(?<![\\p{L}\\p{N}])" + token + "(?![\\p{L}\\p{N}])",
                    "[dato personal omitido]");
            }
        }
        return sanitized.trim();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "serialization-error",
                "No se pudo procesar la información del prediagnóstico.");
        }
    }

    private UUID asUuid(Object value) {
        if (value instanceof UUID uuid) {
            return uuid;
        }
        if (value instanceof String text) {
            return UUID.fromString(text);
        }
        throw new IllegalStateException("El prediagnóstico no contiene un identificador de orden válido.");
    }

    private JsonNode parseJson(Object value) {
        if (value == null) return null;
        try {
            return objectMapper.readTree(value.toString());
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "stored-ai-data-invalid",
                "No se pudo leer la información guardada del prediagnóstico.");
        }
    }

}
