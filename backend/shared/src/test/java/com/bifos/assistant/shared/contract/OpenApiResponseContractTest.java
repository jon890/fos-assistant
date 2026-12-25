package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.swagger.v3.parser.OpenAPIV3Parser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OpenApiResponseContractTest {

    private static final OpenApiResponseContract CONTRACT = new OpenApiResponseContract(
        new OpenAPIV3Parser().readContents("""
                openapi: 3.0.3
                info: {title: 응답 검사 예시, version: 1.0.0}
                paths:
                  /memory/{id}:
                    get:
                      parameters:
                      - {name: id, in: path, required: true, schema: {type: integer}}
                      responses:
                        '200':
                          description: 조회 성공
                          content:
                            application/json:
                              schema:
                                type: array
                                items:
                                  $ref: '#/components/schemas/Row'
                    delete:
                      responses:
                        '204': {description: 삭제 성공}
                  /body-stream:
                    get:
                      responses:
                        '200':
                          description: 본문으로 종류를 고른다
                          content:
                            text/event-stream:
                              schema: {type: string}
                              x-sse-events:
                                by: body-type
                                schemas:
                                  row: {$ref: '#/components/schemas/TypedRow'}
                  /named-stream:
                    get:
                      responses:
                        '200':
                          description: 이벤트 이름으로 종류를 고른다
                          content:
                            text/event-stream:
                              schema: {type: string}
                              x-sse-events:
                                by: event-name
                                schemas:
                                  row: {$ref: '#/components/schemas/Row'}
                components:
                  schemas:
                    Row:
                      type: object
                      required: [id, name]
                      properties:
                        id: {type: integer}
                        name: {type: string, nullable: true}
                        note: {type: string}
                    TypedRow:
                      type: object
                      required: [type, id]
                      properties:
                        type: {type: string, enum: [row]}
                        id: {type: integer}
                """).getOpenAPI());


    @Test
    @DisplayName("필수 칸의 null과 선택 칸 누락을 허용하고 배열 안의 추가 칸은 경고한다")
    void distinguishesMissingNullAndExtra() throws Exception {
        assertThat(check("GET", "/memory/1", 200, "application/json", """
                [{"id":1,"name":null}]
                """)).isEmpty();
        assertThat(check("GET", "/memory/1", 200, "application/json", """
                [{"id":1,"name":"이름","extra":true}]
                """)).singleElement().asString().contains("extra");
    }


    @Test
    @DisplayName("필수 칸 누락과 잘못된 타입 및 허용하지 않은 null을 실패로 본다")
    void failsOnResponseDrift() {
        for (String body : new String[] {"[{ \"id\":1 }]", "[{\"id\":\"1\",\"name\":null}]", "[{\"id\":null,\"name\":null}]"}) {
            assertThatThrownBy(() -> check("GET", "/memory/1", 200, "application/json", body))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("OpenAPI 응답 계약 위반");
        }
    }


    @Test
    @DisplayName("경로와 메서드 및 상태에 맞는 본문을 검사한다")
    void checksOperationAndStatus() throws Exception {
        assertThat(check("DELETE", "/memory/1", 204, null, "")).isEmpty();
        assertThatThrownBy(() -> check("GET", "/memory/1", 204, null, ""))
            .hasMessageContaining("validation.response.status.unknown");
        assertThatThrownBy(() -> check("GET", "/memory/1", 200, "application/json", ""))
            .hasMessageContaining("validation.response.body.missing");
        assertThatThrownBy(() -> check("DELETE", "/memory/1", 204, "application/json", "{}"))
            .hasMessageContaining("validation.response.body.unexpected");
        assertThatThrownBy(() -> check("POST", "/memory/1", 200, null, ""))
            .hasMessageContaining("해당하는 계약 연산이 없다");
    }


    @Test
    @DisplayName("본문의 type으로 고른 SSE 이벤트를 검사하고 연결 유지 주석을 건너뛴다")
    void checksSseBodyType() throws Exception {
        assertThat(check("GET", "/body-stream", 200, "text/event-stream;charset=UTF-8",
            ": ping\n\ndata: {\"type\":\"row\",\"id\":1}\n\n")).isEmpty();
        assertThat(check("GET", "/body-stream", 200, "text/event-stream", ": ping\n")).isEmpty();
        assertThatThrownBy(() -> check("GET", "/body-stream", 200, "text/event-stream",
            "data: {\"type\":\"row\",\"id\":\"1\"}\n\n"))
                .hasMessageContaining("SSE row");
        assertThatThrownBy(() -> check("GET", "/body-stream", 200, "text/event-stream",
            "event: row\ndata: {\"type\":\"other\",\"id\":1}\n\n"))
                .hasMessageContaining("SSE 이벤트가 계약에 없다: other");
    }


    @Test
    @DisplayName("이벤트 이름으로 고른 SSE 스키마가 여러 data 줄과 맞는지 본다")
    void checksNamedSseEvent() throws Exception {
        assertThat(check("GET", "/named-stream", 200, "text/event-stream",
            "event: row\r\ndata: {\"id\":1,\r\ndata: \"name\":null}\r\n\r\n")).isEmpty();
        assertThatThrownBy(() -> check("GET", "/named-stream", 200, "text/event-stream",
            "event: row\ndata: {\"id\":1}\n\n"))
                .hasMessageContaining("SSE row");
        assertThatThrownBy(() -> check("GET", "/named-stream", 200, "text/event-stream",
            "event: other\ndata: {\"type\":\"row\",\"id\":1,\"name\":null}\n\n"))
                .hasMessageContaining("SSE 이벤트가 계약에 없다: other");
    }


    @Test
    @DisplayName("마지막 SSE 이벤트를 빈 줄로 닫지 않으면 실패한다")
    void rejectsUnterminatedSseEvent() {
        assertThatThrownBy(() -> check("GET", "/body-stream", 200, "text/event-stream",
            "data: {\"type\":\"row\",\"id\":\"1\"}\n"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SSE 이벤트가 빈 줄로 끝나지 않았다");
        assertThatThrownBy(() -> check("GET", "/named-stream", 200, "text/event-stream",
            "event: row\ndata: {\"id\":1,\"name\":null}"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SSE 이벤트가 빈 줄로 끝나지 않았다");
    }


    @Test
    @DisplayName("이름만 적고 본문 없이 닫은 SSE 이벤트는 실패한다")
    void rejectsSseEventWithoutData() {
        assertThatThrownBy(() -> check("GET", "/named-stream", 200, "text/event-stream",
            "event: row\n: ping\n\n"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("SSE 이벤트에 data가 없다");
    }


    private static List<String> check(String method, String uri, int status, String contentType, String body)
        throws Exception {
        var response = new MockHttpServletResponse();
        response.setStatus(status);
        response.setContentType(contentType);
        response.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        return CONTRACT.validate(new MockHttpServletRequest(method, uri), response, null);
    }
}
