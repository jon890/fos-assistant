package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.chat.attachment.application.MediaObservationInputReader;
import com.bifos.assistant.chat.attachment.application.MediaObservationPages;
import com.bifos.assistant.chat.attachment.application.MediaObservationService;
import com.bifos.assistant.chat.attachment.application.dto.MediaObservationView;
import com.bifos.assistant.chat.attachment.application.dto.ObservationProvenance;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 서명된 현재 대화의 모델 선언을 저장한다. 실행 출처와 실제 모델의 검증 여부는 구분한다. */
@Slf4j
@Service
public class McpMediaObservationTools {
    private final RunRetryBudget retries = new RunRetryBudget();
    public static final String LIST = "list_media_observations";
    public static final String RECORD = "record_media_observation";
    private final MediaObservationPages pages;
    private final MediaObservationService observations;
    private final MediaObservationInputReader reader;
    private final McpCurrentCallerGuard guard;
    private final ObjectMapper json;


    public McpMediaObservationTools(
        MediaObservationPages pages,
        MediaObservationService observations,
        MediaObservationInputReader reader,
        McpCurrentCallerGuard guard,
        ObjectMapper json) {
        this.pages = pages;
        this.observations = observations;
        this.reader = reader;
        this.guard = guard;
        this.json = json;
    }


    public Map<String, Object> list(McpCaller caller, String afterAssetId, int limit) {
        return guarded(caller, LIST, () -> {
            var page = pages.list(caller.user(), caller.originExecution().conversationId(), afterAssetId, limit);
            ObjectNode result = json.createObjectNode();
            var items = result.putArray("items");
            page.items().forEach(view -> items.add(response(view)));
            result.put("nextAfterAssetId", page.nextAfterAssetId());
            return result;
        });
    }


    public Map<String, Object> record(
        McpCaller caller, String assetId, long expectedRevision, UUID requestId, JsonNode body) {
        return guarded(caller, RECORD, () -> {
            var source = new ObservationProvenance(
                ObservationProvenanceKind.MODEL_RESULT,
                caller.executionId(),
                "UNKNOWN",
                null,
                "UNKNOWN",
                null,
                ObservationProvenance.SCHEMA_VERSION,
                ObservationProvenance.PROMPT_VERSION,
                null);
            var input = reader.read(body, source);
            return response(observations.record(
                caller.user(),
                caller.originExecution().conversationId(),
                MediaObservationInputReader.assetId(assetId),
                expectedRevision,
                requestId,
                input,
                source));
        });
    }


    /** 권한 조회는 짧은 별도 트랜잭션이다. 저장은 기존 서비스의 독립 commit 경계를 유지한다. */
    private Map<String, Object> guarded(McpCaller caller, String tool, Supplier<JsonNode> action) {
        try {
            guard.requireCurrent(caller);
            JsonNode result = action.get();
            guard.requireCurrent(caller);
            return McpToolService.success(ExternalData.wrap(json.writeValueAsString(result)));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                throw MediaObservationInputReader.invalid();
            }
            if (ex.code() == ErrorCode.MCP_CALL_CONTEXT_INVALID) {
                return McpToolService.failure(McpToolService.INVALID_CONTEXT);
            }
            if (ex.code() == ErrorCode.INTERNAL_ERROR) {
                return McpToolService.retryServerFailure(retries, caller, tool);
            }
            if (ex.code() == ErrorCode.MEDIA_OBSERVATION_CONFLICT
                && ex.getMessage() != null
                && ex.getMessage().matches("revision=[0-9]+")) {
                try {
                    return failure(ex.code(), Long.parseLong(ex.getMessage().substring("revision=".length())));
                } catch (NumberFormatException ignored) {
                    return failure(ex.code(), null);
                }
            }
            return failure(ex.code(), null);
        } catch (RuntimeException ex) {
            // 예외 메시지에는 사진 속 글이 섞일 수 있어 종류만 남긴다.
            log.warn("media observation tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return McpToolService.retryServerFailure(retries, caller, tool);
        }
    }


    private ObjectNode response(MediaObservationView view) {
        ObjectNode result = json.valueToTree(view);
        String assurance = view.observation() == null || view.provenance() == null
            ? null
            : view.provenance().kind() == ObservationProvenanceKind.USER_CORRECTION
                ? "USER_CORRECTION"
                : "MODEL_UNVERIFIED";
        result.put("sourceAssurance", assurance);
        return result;
    }


    private Map<String, Object> failure(ErrorCode code, Long revision) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", code.name());
        if (revision != null) {
            result.put("currentRevision", revision);
        }
        return McpToolService.jsonFailure(result, nextFor(code));
    }


    /** 사진 관찰 도구의 JSON 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    static ToolFailureText nextFor(ErrorCode code) {
        return switch (code) {
            case MEDIA_OBSERVATION_CONFLICT -> ToolFailureText.alternative(code.name(), "currentRevision 으로 다시 읽고 고쳐 부른다");
            case INTERNAL_ERROR -> ToolFailureText.alternative(code.name(), McpToolService.SERVER_FAILURE_NEXT);
            default -> ToolFailureText.askUser(code.name());
        };
    }


    public Map<String, Object> listDefinition() {
        return definition(
            LIST,
            "현재 대화의 사진 관찰을 읽는다. 본문·coverage는 제출자의 선언이며 모델 신원·판독 품질은 미검증이다. "
                + "부족한 범위는 attachment_inspect로 원본을 확인한다. 사용자 정정을 우선하고 권한 오류는 새 대화에서 재시도한다.",
            Map.of(
                "afterAssetId",
                Map.of("type", List.of("string", "null"), "pattern", "^[1-9][0-9]*$"),
                "limit",
                Map.of("type", List.of("integer", "null"), "minimum", 1, "maximum", 30)),
            List.of());
    }


    public Map<String, Object> recordDefinition() {
        return definition(
            RECORD,
            "현재 대화에서 직접 확인한 사진의 모델 관찰만 제출한다. 확인 범위를 coverage에 적는다. "
                + "provider/model은 UNKNOWN으로 보존되고 MODEL_UNVERIFIED다. 사용자 정정을 바꾸지 못한다. "
                + "충돌은 currentRevision을 다시 읽고 판단한다. 권한 오류는 새 대화에서 재시도한다.",
            Map.of(
                "assetId",
                Map.of("type", "string", "pattern", "^[1-9][0-9]*$"),
                "expectedRevision",
                Map.of("type", "integer", "minimum", 0),
                "requestId",
                Map.of("type", "string", "format", "uuid"),
                "observation",
                observationSchema()),
            List.of("assetId", "expectedRevision", "requestId", "observation"));
    }


    private static Map<String, Object> observationSchema() {
        var region = object(
            Map.of(
                "x",
                Map.of("type", "number", "minimum", 0, "maximum", 1),
                "y",
                Map.of("type", "number", "minimum", 0, "maximum", 1),
                "width",
                Map.of("type", "number", "exclusiveMinimum", 0, "maximum", 1),
                "height",
                Map.of("type", "number", "exclusiveMinimum", 0, "maximum", 1)),
            List.of("x", "y", "width", "height"));
        var coverage = object(
            Map.of(
                "mode",
                Map.of("type", "string", "enum", List.of("ORIGINAL", "OVERVIEW", "CROP", "FIRST_FRAME")),
                "region",
                Map.of("anyOf", List.of(region, Map.of("type", "null"))),
                "frame",
                Map.of("type", List.of("integer", "null"), "enum", Arrays.asList(0, null))),
            List.of("mode"));
        var claim = object(
            Map.of(
                "kind",
                Map.of("type", "string", "enum", List.of("VISUAL", "OCR")),
                "text",
                Map.of("type", "string", "minLength", 1, "maxLength", 500),
                "confidence",
                Map.of("type", "string", "enum", List.of("CONFIRMED", "UNCERTAIN")),
                "evidence",
                Map.of(
                    "type",
                    "array",
                    "minItems",
                    1,
                    "maxItems",
                    32768,
                    "items",
                    Map.of("type", "string", "minLength", 1, "maxLength", 500))),
            List.of("kind", "text", "confidence", "evidence"));
        return object(
            Map.of(
                "status",
                Map.of(
                    "type",
                    "string",
                    "enum",
                    List.of("PROCESSING", "SUCCEEDED", "PARTIAL", "FAILED", "NEEDS_REVIEW")),
                "summary",
                Map.of("type", List.of("string", "null"), "maxLength", 2000),
                "claims",
                Map.of("type", List.of("array", "null"), "maxItems", 50, "items", claim),
                "uncertainties",
                Map.of(
                    "type",
                    List.of("array", "null"),
                    "maxItems",
                    30,
                    "items",
                    Map.of("type", "string", "minLength", 1, "maxLength", 500)),
                "coverage",
                Map.of("anyOf", List.of(coverage, Map.of("type", "null"))),
                "errorCode",
                Map.of("type", List.of("string", "null"), "pattern", "^[A-Z][A-Z0-9_]{0,63}$")),
            List.of("status"));
    }


    private static Map<String, Object> definition(
        String name, String description, Map<String, Object> properties, List<String> required) {
        return Map.of("name", name, "description", description, "inputSchema", object(properties, required));
    }


    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "additionalProperties", false, "properties", properties, "required", required);
    }
}
