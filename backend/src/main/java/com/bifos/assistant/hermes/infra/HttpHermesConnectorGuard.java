package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorErrorDetail;
import com.bifos.assistant.hermes.application.dto.ConnectorUnknownDetail;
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


    static RestClient prepareClient(RestClient client, HermesProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(Duration.ofSeconds(2));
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


    static CallResult prepare(RestClient client, String base, String token, String connector, ObjectNode body) {
        if (body == null) {
            log.warn("금융 준비 HTTP 를 보내지 않았다 reason=body");
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }
        // 실패 로그에는 HTTP 상태와 고정 이유, plugin 이 실은 고정 단계·오류 코드만 남긴다. 대시보드의 본문과 cause 는 남기지 않는다.
        int status = 0;
        String reason;
        String stage = "-";
        String code = "-";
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
            if (status != 200 || raw == null || raw.getBytes(StandardCharsets.UTF_8).length > 32768) {
                log.warn("금융 준비 HTTP 가 실패했다 status={} reason={}", status, status != 200 ? "status" : "size");
                return CallResult.failure(ConnectorCallError.UNAVAILABLE);
            }
            JsonNode answer = MAPPER.readTree(raw);
            JsonNode result = answer.get("result");
            reason = answer.path("ok").isBoolean() && !answer.path("ok").booleanValue() ? "not_ok" : "shape";
            if ("not_ok".equals(reason)) {
                // 옛 plugin 은 두 칸을 싣지 않는다. 모양이 다른 값은 로그를 흐리지 않게 버린다.
                stage = fixed(answer.get("stage"), PREPARE_STAGE);
                code = fixed(answer.get("code"), PREPARE_CODE);
            }
            if (answer.path("ok").isBoolean()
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
        return CallResult.failure(ConnectorCallError.UNAVAILABLE);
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


    static CallResult execute(RestClient client, String base, String token, String connector, ObjectNode body) {
        if (body == null) {
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }
        try {
            var response = client.post()
                .uri(base + "/api/connectors/{id}/execute", connector)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, ignored) -> {
                })
                .toEntity(String.class);
            int status = response.getStatusCode().value();
            if (Set.of(400, 401, 404).contains(status) || (status == 409 && body.has("execution"))) {
                return CallResult.failure(ConnectorCallError.UNAVAILABLE);
            }
            if (status == 504 && response.getBody() != null) {
                // 결과를 모른다. 커넥터가 선언한 코드와 재시도 식별자만 다시 검증해 싣는다(ADR-20261013 unknown-retry-key).
                throw new ConnectorExecutionUnknown(ConnectorUnknownDetail.fromAnswer(MAPPER.readTree(response.getBody()))
                    .orElse(null));
            }
            if (status != 200 || response.getBody() == null) {
                throw new ConnectorExecutionUnknown();
            }
            JsonNode answer = MAPPER.readTree(response.getBody());
            if (!answer.path("ok").isBoolean()) {
                throw new ConnectorExecutionUnknown();
            }
            if (answer.path("ok").booleanValue()) {
                JsonNode result = answer.get("result");
                if (result == null || result.isNull()) {
                    throw new ConnectorExecutionUnknown();
                }
                return CallResult.success(result).withReadOnly(readOnly(answer));
            }
            return CallResult.failure(
                ConnectorCallError.fromWord(answer.path("error").asString())
                    .orElseThrow(ConnectorExecutionUnknown::new),
                ConnectorErrorDetail.fromAnswer(answer).orElse(null)).withReadOnly(readOnly(answer));
        } catch (ConnectorExecutionUnknown unknown) {
            throw unknown;
        } catch (RuntimeException ignored) {
            throw new ConnectorExecutionUnknown();
        }
    }
}
