package com.bifos.assistant.browser.service;

import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 이미지 서비스가 요청을 받는 순서를 흉내 낸다. 열쇠가 없으면 {@code no_key}, 서명이 다르면 {@code bad_auth}(둘 다 서명 없음), 시각이 60초를
 * 벗어나면 서명한 {@code stale_request} 로 답한다. 응답 본문은 견본 {@code responses.json} 에서 꺼낸다.
 */
public final class FakeServiceEndpoint {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long SKEW_MILLIS = 60_000;
    private static final Pattern NONCE = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");

    private final Clock clock;
    private final JsonNode responses = ServiceFixtures.responses();
    private final List<String> served = new ArrayList<>();
    private final List<JsonNode> bodies = new ArrayList<>();
    private final Map<String, JsonNode> forced = new HashMap<>();
    private byte[] containerKey;
    private boolean chromium = true;


    public FakeServiceEndpoint(Clock clock, byte[] containerKey) {
        this.clock = clock;
        this.containerKey = containerKey;
    }


    public void key(byte[] next) {
        this.containerKey = next;
    }


    public void chromium(boolean alive) {
        this.chromium = alive;
    }


    /** 서명 확인을 지나 동작까지 간 요청의 본문이다. 받은 차례대로 담는다. */
    public List<JsonNode> bodies() {
        return bodies;
    }


    /** 그 동작이 견본의 다른 응답(실패 견본 등)으로 답하게 한다. */
    public void answerWith(String operation, String sample) {
        forced.put("/v1/" + operation, responses.path(sample));
    }


    /** 그 동작이 견본의 성공 응답에서 결과만 바꾼 본문으로 답하게 한다. 모양이 다른 응답을 흉내 낸다. */
    public void answerResult(String operation, JsonNode result) {
        ObjectNode sample = JSON.createObjectNode().put("status", 200);
        sample.putObject("body").put("ok", true).set("result", result);
        forced.put("/v1/" + operation, sample);
    }


    /** 서명 확인을 지나 동작까지 간 요청의 경로다. */
    public List<String> served() {
        return served;
    }


    public ServiceResponse answer(ServiceRequest request) {
        return answer(request.method(), request.uri().getPath(), request.headers(), request.body());
    }


    public ServiceResponse answer(String method, String path, Map<String, String> headers, byte[] body) {
        if (containerKey == null) {
            return unsigned("no_key");
        }
        byte[] authKey = ServiceKeys.authKey(containerKey);
        String time = headers.get(ServiceSignature.TIME);
        String nonce = headers.get(ServiceSignature.NONCE);
        String caller = headers.get(ServiceSignature.CALLER);
        String deadline = headers.get(ServiceSignature.DEADLINE);
        if (time == null || nonce == null || caller == null || deadline == null || !NONCE.matcher(nonce).matches()) {
            return unsigned("bad_auth");
        }
        String expected = ServiceSignature.request(authKey, method, path, caller, time, deadline, nonce, body);
        if (!ServiceSignature.matches(expected, headers.get(ServiceSignature.SIGNATURE))) {
            return unsigned("bad_auth");
        }
        if (Math.abs(clock.millis() - Long.parseLong(time)) > SKEW_MILLIS) {
            return signed(authKey, nonce, "stale_request");
        }
        served.add(path);
        if ("POST".equals(method)) {
            bodies.add(body == null || body.length == 0 ? JSON.createObjectNode() : JSON.readTree(body));
        }
        if (forced.containsKey(path)) {
            return signed(authKey, nonce, forced.get(path));
        }
        String operation = path.substring("/v1/".length());
        return switch (method + " " + path) {
            case "GET /v1/ready" -> signed(authKey, nonce, chromium ? "ready" : "ready_chromium_down");
            case "POST /v1/startup.trim" -> signed(authKey, nonce, chromium ? "startup.trim" : "chromium_unreachable");
            default -> signed(authKey, nonce, "POST".equals(method) && responses.path(operation).path("body").path("ok").asBoolean(false)
                ? operation : "unknown_operation");
        };
    }


    private ServiceResponse unsigned(String name) {
        JsonNode sample = responses.path(name);
        return new ServiceResponse(sample.path("status").asInt(), null, bytes(sample));
    }


    private ServiceResponse signed(byte[] authKey, String nonce, String name) {
        return signed(authKey, nonce, responses.path(name));
    }


    private ServiceResponse signed(byte[] authKey, String nonce, JsonNode sample) {
        int status = sample.path("status").asInt();
        byte[] body = bytes(sample);
        return new ServiceResponse(status, ServiceSignature.response(authKey, nonce, status, body), body);
    }


    private static byte[] bytes(JsonNode sample) {
        return sample.path("body").toString().getBytes(StandardCharsets.UTF_8);
    }
}
