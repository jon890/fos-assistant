package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.util.Yaml;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실제 서버 응답에서 확인한 모양이 계약에 적혀 있는지 본다. 서버 동작은 각 컨트롤러 테스트가 확인한다. */
class ContractShapeTest {

    private static final Map<String, Operation> OPERATIONS = ContractFiles.operations(ContractFiles.load());


    private static Schema<?> resolve(Schema<?> schema) {
        if (schema.get$ref() == null) {
            return schema;
        }
        String name = schema.get$ref().substring(schema.get$ref().lastIndexOf('/') + 1);
        return ContractFiles.load().getComponents().getSchemas().get(name);
    }


    private static Operation operation(String key) {
        Operation operation = OPERATIONS.get(key);
        assertThat(operation).as(key).isNotNull();
        return operation;
    }


    @Test
    @DisplayName("원고 생성과 수정의 요청 본문은 원고 입력의 필수 칸을 적는다")
    void contentDraftRequestRequiresFields() {
        String base = "/api/v1/chat/conversations/{conversationId}/content-drafts";
        Schema<?> create = resolve(operation("POST " + base).getRequestBody().getContent().get("application/json").getSchema());
        assertThat(create.getRequired()).containsExactlyInAnyOrder("title", "category", "tags", "blocks");
        assertThat(create.getAdditionalProperties()).isEqualTo(false);
        assertThat(operation("POST " + base).getResponses()).containsKey("201").doesNotContainKey("200");

        Schema<?> revise = operation("PUT " + base + "/{draftId}").getRequestBody().getContent().get("application/json").getSchema();
        assertThat(revise.getRequired()).containsExactlyInAnyOrder("expectedRevision", "draft");
        assertThat(revise.getAdditionalProperties()).isEqualTo(false);
        assertThat(revise.getProperties().get("expectedRevision").getMaximum()).isEqualByComparingTo("9007199254740991");
        // 생성과 수정이 같은 원고 입력 스키마를 가리킨다
        assertThat(((Schema<?>)revise.getProperties().get("draft")).get$ref()).endsWith("/ContentDraftInput");
    }


    @Test
    @DisplayName("원고 블록은 종류별 필수 칸을 따로 적는다")
    void contentDraftBlocksRequirePerKindFields() {
        var schemas = ContractFiles.load().getComponents().getSchemas();
        assertThat(schemas.get("ContentDraftBlock").getOneOf()).hasSize(4);
        assertThat(schemas.get("ContentDraftParagraphBlock").getRequired()).containsExactlyInAnyOrder("type", "text");
        assertThat(schemas.get("ContentDraftImageBlock").getRequired()).containsExactlyInAnyOrder("type", "assetId");
        assertThat(schemas.get("ContentDraftStickerBlock").getRequired()).containsExactlyInAnyOrder("type", "code");
        assertThat(schemas.get("ContentDraftMapBlock").getRequired()).containsExactlyInAnyOrder("type", "name", "address");
        assertThat(schemas.get("ContentDraftParagraphBlock").getAdditionalProperties()).isEqualTo(false);
    }


    @Test
    @DisplayName("이벤트 스키마는 진입 파일 components 에도 있어 묶음에서 참조가 풀린다")
    void eventSchemasReachableFromEntry() {
        var schemas = ContractFiles.load().getComponents().getSchemas();
        String schemaPrefix = "#/components/schemas/";
        for (String key : List.of("GET /api/v1/chat/conversations/{conversationId}/events",
            "GET /api/v1/notifications/events", "GET /api/v1/browser/screen")) {
            var stream = operation(key).getResponses().get("200").getContent().get("text/event-stream");
            var table = (Map<?, ?>)stream.getExtensions().get("x-sse-events");
            var events = (Map<?, ?>)table.get("schemas");
            assertThat(events).as(key).isNotEmpty();
            for (var event : events.entrySet()) {
                var reference = (String)((Map<?, ?>)event.getValue()).get("$ref");
                assertThat(reference).as("%s %s", key, event.getKey()).startsWith(schemaPrefix);
                assertThat(schemas).as(reference).containsKey(reference.substring(schemaPrefix.length()));
            }
        }
        // connector 는 null 을 허용하는 공용 ConnectorToolName 을 그대로 가리킨다. allOf 로 감싸면 객체 제약이 바깥 nullable 로 풀리지 않는다
        var connector = (Schema<?>)schemas.get("ChatStreamEvent").getProperties().get("connector");
        assertThat(connector.getAllOf()).isNull();
        assertThat(connector.get$ref()).endsWith("/ConnectorToolName");
        var toolName = schemas.get("ConnectorToolName");
        assertThat(toolName.getNullable()).isTrue();
        assertThat(toolName.getProperties()).containsKeys("service", "title", "connectorId");
    }


    @Test
    @DisplayName("플러그인 중계 POST 는 본문 없는 202 와 전달 오류를 적는다")
    void connectorRelayDeclares202AndForwardedErrors() {
        Operation post = operation("POST /internal/connector-relay/{token}");
        assertThat(post.getResponses()).containsKeys("200", "202", "4XX", "5XX");
        assertThat(post.getResponses().get("4XX").getContent()).containsKey("*/*");
        Operation tabs = operation("GET /internal/browser-gateway/{token}/json/list");
        assertThat(tabs.getResponses().get("4XX").getContent()).containsKey("*/*");
        assertThat(tabs.getResponses().get("5XX").getContent()).containsKey("*/*");
    }


    @Test
    @DisplayName("본문 없이 204 로 끝나는 연산은 200 이 아니라 204 를 적는다")
    void noContentOperationsDeclare204() {
        for (String key : List.of("POST /api/v1/browser/screen/input", "DELETE /api/v1/browser", "POST /api/v1/browser/takeover",
            "POST /api/v1/browser/give-back", "DELETE /api/v1/admin/browsers/{id}", "DELETE /api/v1/chat/conversations/{conversationId}", "POST /internal/hermes/attachment-inspect/validate", "DELETE /api/v1/tasks/{taskId}", "POST /internal/hermes/found-links")) {
            assertThat(operation(key).getResponses()).as(key).containsKey("204").doesNotContainKey("200");
        }
    }


    @Test
    @DisplayName("대화 구독 이벤트 표에 맡긴 실행의 두 이벤트가 있고 DTO 의 null 칸을 받는다")
    void conversationEventsListDelegationEvents() throws Exception {
        Operation events = operation("GET /api/v1/chat/conversations/{conversationId}/events");
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)events.getResponses().get("200").getContent().get("text/event-stream")
            .getExtensions().get("x-sse-events");
        @SuppressWarnings("unchecked")
        Map<String, Object> schemas = (Map<String, Object>)table.get("schemas");
        assertThat(schemas).containsKeys("delegation_activity", "task_progress", "delta", "done");

        // 이벤트 스키마는 x-sse-events 로만 가리켜 읽은 계약의 components 에 없다. 영역 파일에서 직접 읽는다.
        var chat = Yaml.mapper().readTree(ContractFiles.CONTRACT_DIR.resolve("chat.yaml").toFile());
        assertThat(chat.at("/components/schemas/ChatStreamEvent/properties/detail/nullable").asBoolean()).isTrue();
    }


    @Test
    @DisplayName("연결 실행 지원 요청은 서버가 읽는 칸을 모두 필수로 적는다")
    void supportRequestRequiresFields() {
        Schema<?> body = resolve(operation("POST /internal/connector-executions/support").getRequestBody().getContent().get("application/json").getSchema());
        assertThat(body.getRequired()).containsExactlyInAnyOrder("v", "protocol", "bindingId", "connectionId",
            "connectionUpdatedAt", "manifestSha256", "nonce", "profile", "connectorId");
        for (String id : List.of("bindingId", "connectionId")) {
            Pattern range = Pattern.compile(body.getProperties().get(id).getPattern());
            for (String ok : List.of("1", "123", "9223372036854775807", "9223372036854775806", "1000000000000000000")) {
                assertThat(range.matcher(ok).find()).as(id + " " + ok).isTrue();
            }
            for (String bad : List.of("0", "01", "9223372036854775808", "9999999999999999999", "10000000000000000000", "-1", "")) {
                assertThat(range.matcher(bad).find()).as(id + " " + bad).isFalse();
            }
        }
        Pattern instant = Pattern.compile(body.getProperties().get("connectionUpdatedAt").getPattern());
        for (String ok : List.of("2026-10-10T00:00:02Z", "2026-10-10T00:00:02.500Z", "2026-10-10T00:00:02.123456Z",
            "2026-10-10T00:00:02.000123Z", "2026-10-10T00:00:02.123400Z")) {
            assertThat(instant.matcher(ok).find()).as(ok).isTrue();
        }
        for (String bad : List.of("2026-10-10T00:00:02.000Z", "2026-10-10T00:00:02.123000Z", "2026-10-10T00:00:02.000000Z",
            "2026-13-10T00:00:02Z", "2026-10-10T24:00:02Z", "2026-10-10T00:00:02.1234567Z", "2026-10-10T00:00:02+00:00")) {
            assertThat(instant.matcher(bad).find()).as(bad).isFalse();
        }
        var protocol = resolve(body.getProperties().get("protocol"));
        assertThat(protocol.getEnum().stream().map(String::valueOf).toList()).containsExactly("approval-claim-v2");
        assertThat(body.getProperties().get("v").getEnum()).isNull();
        for (String text : List.of("profile", "connectorId")) {
            Pattern visible = Pattern.compile(body.getProperties().get(text).getPattern());
            assertThat(visible.matcher("fos").find()).isTrue();
            assertThat(visible.matcher("   ").find()).isFalse();
            assertThat(visible.matcher("\u00a0").find()).as(text + " NBSP").isTrue();
            assertThat(visible.matcher("fos\u007f").find()).as(text + " DEL").isFalse();
            assertThat(visible.matcher("a\u0000b").find()).as(text + " NUL").isFalse();
            assertThat(visible.matcher("\u3000 ").find()).as(text + " 전각 공백").isFalse();
        }
        assertThat(body.getProperties().get("nonce").getPattern()).contains("-4[0-9a-f]{3}-[89ab]");
        assertThat(body.getProperties().get("manifestSha256").getPattern()).isEqualTo("^[0-9a-f]{64}$");
    }


    @Test
    @DisplayName("브라우저 탭 중계는 실제 미디어 타입을 적고 거절 응답은 빈 본문과 전달 본문을 모두 허용한다")
    void gatewayRelayMediaTypes() {
        Operation close = operation("GET /internal/browser-gateway/{token}/json/close/{id}");
        assertThat(close.getResponses().get("200").getContent()).containsKey("text/plain");
        Operation list = operation("GET /internal/browser-gateway/{token}/json/list");
        assertThat(list.getResponses().get("200").getContent()).containsKey("application/json");
        assertThat(list.getResponses().get("4XX").getContent()).containsKey("*/*");
        Operation relay = operation("POST /internal/connector-relay/{token}");
        assertThat(relay.getRequestBody()).isNotNull();
        assertThat(relay.getResponses().get("200").getContent()).containsKeys("application/json", "text/event-stream");
    }


    @Test
    @DisplayName("Chrome 오류를 빈 502 로 바꾸는 경로는 그 동작을 적고 탭 닫기와 활성화는 전달을 적는다")
    void gatewayJsonRewritesUpstreamErrors() {
        for (String path : List.of("json", "json/list", "json/new", "json/version")) {
            Operation op = operation((path.equals("json/new") ? "PUT " : "GET ") + "/internal/browser-gateway/{token}/" + path);
            assertThat(op.getResponses().get("5XX").getDescription()).as(path).contains("502");
            assertThat(op.getResponses().get("4XX").getDescription()).as(path).doesNotContain("그대로 넘긴다");
        }
        Operation close = operation("GET /internal/browser-gateway/{token}/json/close/{id}");
        assertThat(close.getResponses().get("4XX").getDescription()).contains("그대로 넘긴다");
    }


    @Test
    @DisplayName("이미지 검사 응답은 JSON 이 아니라 이미지 bytes 이고 임의 JSON 값과 원고 배열 칸은 실제 모양으로 적는다")
    void attachmentInspectAndJsonValues() {
        var ok = operation("POST /internal/hermes/attachment-inspect").getResponses().get("200").getContent();
        assertThat(ok.keySet()).containsExactlyInAnyOrder("image/jpeg", "image/png", "image/gif", "image/webp");
        assertThat(ok.get("image/png").getSchema().getFormat()).isEqualTo("binary");
        var schemas = ContractFiles.load().getComponents().getSchemas();
        Schema<?> json = schemas.get("JsonNode");
        assertThat(json.getType()).isNull();
        assertThat(json.getProperties()).isNull();
        Schema<?> canonical = schemas.get("CanonicalDraft");
        assertThat(canonical.getProperties().get("tags").getType()).isEqualTo("array");
        assertThat(canonical.getProperties().get("blocks").getType()).isEqualTo("array");
    }


    @Test
    @DisplayName("파일과 이미지를 돌려주는 연산은 JSON 이 아니라 실제 미디어 타입의 binary 로 적는다")
    void binaryOperationsDeclareBinaryContent() {
        for (String key : List.of("GET /api/v1/artifact-vault/{id}/archive", "GET /api/v1/artifact-vault/{id}/content",
            "GET /api/v1/artifact-vault/{id}/files/{path}", "GET /api/v1/chat/conversations/{conversationId}/files/{path}",
            "GET /api/v1/chat/conversations/{conversationId}/attachments/{attachmentId}", "GET /api/v1/workspace/files/{path}",
            "GET /api/v1/chat/conversations/{conversationId}/executions/{executionId}/browser-frame",
            "POST /internal/hermes/image-source", "POST /internal/hermes/attachment-inspect")) {
            var content = operation(key).getResponses().get("200").getContent();
            assertThat(content).as(key).isNotNull().doesNotContainKey("application/json");
            content.values().forEach(media -> {
                assertThat(media.getSchema().getType()).as(key).isEqualTo("string");
                assertThat(media.getSchema().getFormat()).as(key).isEqualTo("binary");
            });
        }
        assertThat(operation("GET /api/v1/chat/conversations/{conversationId}/executions/{executionId}/browser-frame").getResponses())
            .containsKey("204");
    }


    @Test
    @DisplayName("로그인 카드 요청은 base64 문자열이 아니라 JSON 객체로 적는다")
    void loginCardBodiesAreObjects() {
        String base = "POST /api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/login";
        for (String suffix : List.of("", "/action", "/method")) {
            Schema<?> body = resolve(operation(base + suffix).getRequestBody().getContent().get("application/json").getSchema());
            assertThat(body.getType()).as(suffix).isEqualTo("object");
            assertThat(body.getAdditionalProperties()).as(suffix).isEqualTo(false);
        }
        Schema<?> action = resolve(operation(base + "/action").getRequestBody().getContent().get("application/json").getSchema());
        assertThat(action.getRequired()).containsExactly("action");
        Schema<?> method = resolve(operation(base + "/method").getRequestBody().getContent().get("application/json").getSchema());
        assertThat(method.getRequired()).containsExactlyInAnyOrder("name", "label");
    }


    private static String refName(Schema<?> schema) {
        String ref = schema.get$ref();
        return ref == null ? null : ref.substring(ref.lastIndexOf('/') + 1);
    }


    @Test
    @DisplayName("이름만 같은 서로 다른 DTO 는 서로 다른 스키마를 참조한다")
    void sameNamedDtosUseDistinctSchemas() {
        assertThat(refName(operation("GET /api/v1/agents/{code}/proactive-check").getResponses().get("200").getContent()
            .get("application/json").getSchema())).isEqualTo("ProactiveCheckStatus");
        assertThat(refName(operation("POST /api/v1/connections/{id}").getRequestBody().getContent().get("application/json").getSchema()))
            .isEqualTo("ConnectionValuesRequest");
        assertThat(refName(operation("POST /api/v1/admin/shared-instructions/{key}/restore").getRequestBody().getContent()
            .get("application/json").getSchema())).isEqualTo("SharedInstructionRestoreRequest");
        var schemas = ContractFiles.load().getComponents().getSchemas();
        assertThat(schemas.get("WorkspaceAgentView").getProperties()).containsOnlyKeys("code", "name", "shared");
        assertThat(schemas.get("AttentionItemView").getProperties()).containsKeys("itemKey", "stateKey", "why", "followUp", "report");
        assertThat(schemas.get("PurgePreviewItem").getProperties()).containsOnlyKeys("table", "action", "rows");
        assertThat(schemas.get("LoginOption").getProperties()).containsOnlyKeys("name", "label", "site");
    }


    @Test
    @DisplayName("로컬 시각, 읽지 않은 알림의 null, 작업 기록 원문은 서버가 주고받는 모양으로 적는다")
    void localTimeNullableAndWorkLogRaw() {
        var schemas = ContractFiles.load().getComponents().getSchemas();
        for (String name : List.of("ScheduleRequest", "ScheduleView")) {
            Schema<?> fireAt = (Schema<?>)schemas.get(name).getProperties().get("fireAt");
            assertThat(fireAt.getFormat()).as(name).isNull();
            Pattern local = Pattern.compile(fireAt.getPattern());
            assertThat(local.matcher("2099-11-01T09:00").find()).isTrue();
            assertThat(local.matcher("2099-11-01T09:00:30").find()).isTrue();
            assertThat(local.matcher("2099-11-01T09:00:00Z").find()).isFalse();
        }
        assertThat(((Schema<?>)schemas.get("NotificationView").getProperties().get("readAt")).getNullable()).isTrue();
        for (String field : List.of("cron", "fireAt")) {
            assertThat(((Schema<?>)schemas.get("ScheduleView").getProperties().get(field)).getNullable()).as(field).isTrue();
        }
        assertThat(((Schema<?>)schemas.get("ConversationView").getProperties().get("agentName")).getNullable()).isTrue();
        for (String field : List.of("lastError", "startedAt", "lastActiveAt")) {
            assertThat(((Schema<?>)schemas.get("BrowserView").getProperties().get(field)).getNullable()).as(field).isTrue();
        }
        for (String field : List.of("savedAt", "lastUsedAt")) {
            assertThat(((Schema<?>)schemas.get("Item").getProperties().get(field)).getNullable()).as(field).isTrue();
        }
        assertThat(schemas.get("LoginMethod").getNullable()).isTrue();
        Schema<?> raw = operation("GET /api/v1/work-log/{publicId}/raw").getResponses().get("200").getContent()
            .get("application/json").getSchema();
        assertThat(raw.getOneOf()).hasSize(2);
        assertThat(schemas.get("WorkLogRawText").getRequired()).containsExactly("text");
        assertThat(schemas.get("WorkLogRawHead").getRequired()).containsExactlyInAnyOrder("head", "bytes", "sha256");
    }
}
