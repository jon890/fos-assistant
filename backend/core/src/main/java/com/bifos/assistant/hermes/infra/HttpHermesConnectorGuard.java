package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorUnknownDetail;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 금융 소비 경로의 strict 입력과 읽기 전용 준비 전송이다. 운영 승인 경로는 아직 호출하지 않는다. */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class HttpHermesConnectorGuard {
    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    /** 대시보드 plugin 이 금융 준비 실패에 싣는 고정 단계 코드의 모양이다. */
    private static final String PREPARE_STAGE = "[a-z_]{1,32}";
    /** 플러그인이 선언한 오류 코드나 SDK 거절 코드의 모양이다. 없으면 plugin 이 {@code -} 를 싣는다. */
    private static final String PREPARE_CODE = "[A-Za-z0-9_-]{1,64}";
    /** 준비 도구가 직접 거절한 단계다. 이 단계의 선언된 오류 코드만 모델에게 전한다(ADR-20261013 / financial-order-opening). */
    static final String PREPARE_TOOL_STAGE = "prepare_tool";


    static ObjectNode approved(String profile, String tool, ConnectorApprovedExecution execution) {
        try {
            String raw = execution.argsJson();
            if (raw.getBytes(StandardCharsets.UTF_8).length > 16384
                || !Sha256.hex(raw).equals(execution.argsSha256())
                || execution.ticket() == null
                || !execution.ticket().matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{43}")
                || execution.ticket().length() > 4096) {
                return null;
            }
            ObjectNode body = body(profile, tool, raw);
            if (body == null) {
                return null;
            }
            JsonNode payload = MAPPER.readTree(
                Base64.getUrlDecoder().decode(execution.ticket().split("\\.")[0]));
            if (!payload.path("argsSha256").isString()
                || !execution.argsSha256().equals(payload.path("argsSha256").stringValue())) {
                return null;
            }
            ObjectNode guard = body.putObject("execution");
            guard.put("v", 1);
            guard.put("protocol", "approval-claim-v2");
            guard.put("ticket", execution.ticket());
            guard.put("argsJson", raw);
            guard.put("argsSha256", execution.argsSha256());
            if (execution.resume() != null) {
                // 사람 화면에서 멈춘 승인을 이어 간다. 대시보드가 같은 모양을 다시 보고 플러그인에 env 로 넘긴다.
                ObjectNode resume = guard.putObject("resume");
                // 나눈 주문서 채우기의 첫 단계는 남긴 탭이 없다(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」).
                if (execution.resume().tab() != null) {
                    resume.put("tab", execution.resume().tab());
                }
                resume.put("step", execution.resume().step());
            }
            return body;
        } catch (Exception ignored) {
            return null;
        }
    }


    static ObjectNode body(String profile, String tool, String raw) {
        try {
            JsonNode args = MAPPER.readTree(raw);
            if (!args.isObject() || raw.getBytes(StandardCharsets.UTF_8).length > 16384) {
                return null;
            }
            ObjectNode body = MAPPER.createObjectNode();
            body.put("profile", profile);
            body.put("hermes_tool", tool);
            body.set("args", args);
            return body;
        } catch (RuntimeException ignored) {
            return null;
        }
    }


    /** 금융 준비의 읽기 제한이다. 대시보드의 준비 한도(15초)보다 길고, 앞뒤의 연결 확인까지 더한 금융 준비의 기한(22초)보다 짧다. */
    static final Duration PREPARE_READ_TIMEOUT = Duration.ofSeconds(17);


    static RestClient prepareClient(RestClient client, HermesProperties properties, Duration readTimeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(readTimeout);
        return client.mutate().requestFactory(factory).build();
    }


    static JsonNode supportState(JsonNode node) {
        if (node != null
            && node.isObject()
            && node.path("protocol").isString()
            && "approval-claim-v2".equals(node.path("protocol").stringValue())
            && node.path("state").isString()
            && Set.of("unsupported", "pending", "verified")
                .contains(node.path("state").stringValue())
            && Set.of("protocol", "state", "bindingId", "connectionId", "connectionUpdatedAt", "manifestSha256")
                .containsAll(node.propertyNames())
            && node.properties().stream().allMatch(entry -> entry.getValue().isString())
            && ("unsupported".equals(node.path("state").stringValue())
                || (node.size() == 6
                    && node.path("bindingId").stringValue().matches("[1-9][0-9]{0,18}")
                    && node.path("connectionId").stringValue().matches("[1-9][0-9]{0,18}")
                    && node.path("manifestSha256").stringValue().matches("[0-9a-f]{64}")))) {
            return node;
        }
        return MAPPER.createObjectNode().put("protocol", "approval-claim-v2").put("state", "unsupported");
    }


    /**
     * 상품 고르기 카드 준비의 읽기 제한이다. 대시보드(20초)보다 길고 fos-ctx 의 판정 대기(25초)보다 짧다
     * (docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
     */
    static final Duration OFFER_READ_TIMEOUT = Duration.ofSeconds(22);
    /** 카드 원문 응답의 크기 상한이다. 대시보드의 카드 원문 상한(128KiB)에 응답 틀을 더한 값이다. */
    private static final int OFFER_RESPONSE_BYTES = 140_000;


    static RestClient offerClient(RestClient client, HermesProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(OFFER_READ_TIMEOUT);
        return client.mutate().requestFactory(factory).build();
    }


    static CallResult prepare(RestClient client, String base, String token, String connector, ObjectNode body) {
        return prepared(client, base, token, connector, body, false);
    }


    /** 상품 고르기 카드 도구를 준비 경로로 부른다. 결과의 칸 검사는 Control Plane 의 카드 원문 검사가 한다. */
    static CallResult offer(RestClient client, String base, String token, String connector, ObjectNode body) {
        return prepared(client, base, token, connector, body, true);
    }


    private static CallResult prepared(RestClient client, String base, String token, String connector, ObjectNode body,
        boolean offer) {
        if (body == null) {
            log.warn("금융 준비 HTTP 를 보내지 않았다 reason=body");
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }
        // 실패 로그에는 HTTP 상태와 고정 이유, plugin 이 실은 고정 단계·오류 코드만 남긴다. 대시보드의 본문과 cause 는 남기지 않는다.
        int status = 0;
        String reason;
        String stage = "-";
        String code = "-";
        ConnectorErrorDetail declared = null;
        try {
            var response = client.post()
                .uri(base + "/api/connectors/{id}/prepare", connector)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, ignored) -> {
                })
                .toEntity(String.class);
            String raw = response.getBody();
            status = response.getStatusCode().value();
            if (status != 200 || raw == null || raw.getBytes(StandardCharsets.UTF_8).length > (offer ? OFFER_RESPONSE_BYTES : 32768)) {
                log.warn("금융 준비 HTTP 가 실패했다 status={} reason={}", status, status != 200 ? "status" : "size");
                return CallResult.failure(ConnectorCallError.UNAVAILABLE);
            }
            JsonNode answer = MAPPER.readTree(raw);
            JsonNode result = answer.get("result");
            boolean refused = answer.path("ok").isBoolean() && !answer.path("ok").booleanValue();
            reason = refused ? "not_ok" : "shape";
            if (refused) {
                // 옛 plugin 은 두 칸을 싣지 않는다. 모양이 다른 값은 로그를 흐리지 않게 버린다.
                stage = fixed(answer.get("stage"), PREPARE_STAGE);
                code = fixed(answer.get("code"), PREPARE_CODE);
                // 준비 도구가 선언된 코드로 거절했을 때만 코드와 복구 어휘를 넘긴다. 대시보드가 errors 표로 거른 코드이고 모양은
                // ConnectorErrorDetail 이 다시 본다. 소문자인 SDK 거절 코드와 다른 단계의 코드는 로그에만 남는다.
                if (PREPARE_TOOL_STAGE.equals(stage)) {
                    declared = ConnectorErrorDetail.fromAnswer(answer)
                        .map(found -> new ConnectorErrorDetail(found.code(), found.details(), found.recovery()))
                        .orElse(null);
                }
            }
            if (offer && answer.path("ok").isBoolean() && answer.path("ok").booleanValue() && result != null && result.isObject()) {
                return CallResult.success(result);
            }
            if (!offer
                && answer.path("ok").isBoolean()
                && answer.path("ok").booleanValue()
                && result != null
                && result.isObject()
                && result.propertyNames().equals(Set.of("v", "executionArgs", "summary"))
                && result.path("v").isInt()
                && result.path("v").intValue() == 1
                && result.path("executionArgs").isObject()
                && result.path("summary").isObject()) {
                return CallResult.success(result);
            }
        } catch (RuntimeException ignored) {
            // 읽기 전용 준비는 재시도 없이 미지원으로 끝낸다. 원문과 cause는 남기지 않는다.
            reason = status == 0 ? "transport" : "unreadable";
        }
        log.warn("금융 준비 HTTP 가 실패했다 status={} reason={} stage={} code={}", status, reason, stage, code);
        return CallResult.failure(ConnectorCallError.UNAVAILABLE, declared);
    }


    private static String fixed(JsonNode value, String pattern) {
        return value != null && value.isString() && value.stringValue().matches(pattern) ? value.stringValue() : "-";
    }


    /**
     * 실행 응답의 {@code read_only} 칸이다. 옛 대시보드 plugin 은 내지 않고, 없거나 boolean 이 아니면 null 이다. null 은 표시를 거두지
     * 않는다.
     */
    private static Boolean readOnly(JsonNode answer) {
        JsonNode value = answer.get("read_only");
        return value != null && value.isBoolean() ? value.booleanValue() : null;
    }


    /**
     * 승인한 실행을 한 번 보낸다. 성공이 아닌 결과마다 HTTP 상태와 고정 이유를 진단 줄로 남긴다. 같은 {@code unavailable} 이라도
     * 대시보드가 실행 전에 거절했는지, 플러그인이 선언한 오류로 끝났는지, 응답을 잃었는지를 이 줄로 가린다. 본문, 인자, ticket,
     * cause 는 남기지 않고 선언된 오류 코드만 남긴다.
     */
    static CallResult execute(RestClient client, String base, String token, String connector, ObjectNode body) {
        return executeAt("execute", client, base, token, connector, body);
    }


    /** 파일 보내기다. 실행과 같은 규칙으로 답을 읽는다. 크기 상한을 넘은 413 도 플러그인을 띄우기 전의 거절이다. */
    static CallResult sendFile(RestClient client, String base, String token, String connector, ObjectNode body) {
        return executeAt("send-file", client, base, token, connector, body);
    }


    private static CallResult executeAt(
        String route, RestClient client, String base, String token, String connector, ObjectNode body) {
        if (body == null) {
            log.warn("커넥터 실행 HTTP 를 보내지 않았다 connector={} reason=body", connector);
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }
        int status = 0;
        try {
            var response = client.post()
                .uri(base + "/api/connectors/{id}/" + route, connector)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, ignored) -> {
                })
                .toEntity(String.class);
            status = response.getStatusCode().value();
            if (Set.of(400, 401, 404, 413).contains(status) || (status == 409 && body.has("execution"))) {
                // 대시보드가 플러그인을 띄우기 전에 거절했다. 상태로 어느 검사인지 가린다(400 본문 모양, 401 profile, 404 설치, 409 금융 보호 맥락).
                log.warn("커넥터 실행 HTTP 가 실행 전에 거절됐다 connector={} status={} reason=rejected", connector, status);
                return CallResult.failure(ConnectorCallError.UNAVAILABLE);
            }
            if (status == 504 && response.getBody() != null) {
                // 결과를 모른다. 커넥터가 선언한 코드와 재시도 식별자만 다시 검증해 싣는다(ADR-20261013 unknown-retry-key).
                var detail = ConnectorUnknownDetail.fromAnswer(MAPPER.readTree(response.getBody())).orElse(null);
                log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status=504 reason={}", connector,
                    detail == null ? "timeout_or_after_send" : "declared_unknown");
                throw new ConnectorExecutionUnknown(detail);
            }
            if (status != 200 || response.getBody() == null) {
                log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status={} reason=status", connector, status);
                throw new ConnectorExecutionUnknown();
            }
            JsonNode answer = MAPPER.readTree(response.getBody());
            if (!answer.path("ok").isBoolean()) {
                log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status=200 reason=shape", connector);
                throw new ConnectorExecutionUnknown();
            }
            if (answer.path("ok").booleanValue()) {
                JsonNode result = answer.get("result");
                if (result == null || result.isNull()) {
                    log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status=200 reason=no_result", connector);
                    throw new ConnectorExecutionUnknown();
                }
                return CallResult.success(result).withReadOnly(readOnly(answer));
            }
            var error = ConnectorCallError.fromWord(answer.path("error").asString()).orElse(null);
            if (error == null) {
                log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status=200 reason=error_word", connector);
                throw new ConnectorExecutionUnknown();
            }
            var detail = ConnectorErrorDetail.fromAnswer(answer).orElse(null);
            // 선언된 코드가 없으면 대시보드가 도구를 부르기 전에 멈춘 것이다(자식 실행 실패, 호출 한도 등).
            log.warn("커넥터 실행이 실패로 끝났다 connector={} error={} code={}", connector, error.word(),
                detail == null ? "-" : detail.code());
            return CallResult.failure(error, detail).withReadOnly(readOnly(answer));
        } catch (ConnectorExecutionUnknown unknown) {
            throw unknown;
        } catch (RuntimeException failure) {
            // 응답을 잃었다. 상태가 0 이면 연결이나 읽기 시간 제한이다. 예외 메시지에는 주소가 섞일 수 있어 종류만 남긴다.
            log.warn("커넥터 실행 HTTP 가 결과를 모른다 connector={} status={} reason={} kind={}", connector, status,
                status == 0 ? "transport" : "unreadable", failure.getClass().getSimpleName());
            throw new ConnectorExecutionUnknown();
        }
    }
}
