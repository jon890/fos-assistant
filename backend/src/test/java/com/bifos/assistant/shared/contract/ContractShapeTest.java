package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.util.Yaml;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import java.util.Map;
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
    }


    @Test
    @DisplayName("본문 없이 204 로 끝나는 연산은 200 이 아니라 204 를 적는다")
    void noContentOperationsDeclare204() {
        for (String key : List.of("POST /api/v1/browser/screen/input", "DELETE /api/v1/browser", "POST /api/v1/browser/takeover",
            "POST /api/v1/browser/give-back", "DELETE /api/v1/admin/browsers/{id}", "DELETE /api/v1/chat/conversations/{conversationId}")) {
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
    }


    @Test
    @DisplayName("브라우저 탭 중계는 실제 미디어 타입을 적고 거절 응답에 본문이 없다")
    void gatewayRelayMediaTypes() {
        Operation close = operation("GET /internal/browser-gateway/{token}/json/close/{id}");
        assertThat(close.getResponses().get("200").getContent()).containsKey("text/plain");
        Operation list = operation("GET /internal/browser-gateway/{token}/json/list");
        assertThat(list.getResponses().get("200").getContent()).containsKey("application/json");
        assertThat(list.getResponses().get("4XX").getContent()).isNull();
        Operation relay = operation("POST /internal/connector-relay/{token}");
        assertThat(relay.getRequestBody()).isNotNull();
        assertThat(relay.getResponses().get("200").getContent()).containsKeys("application/json", "text/event-stream");
    }
}
