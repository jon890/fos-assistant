package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.orchestration.trace.application.dto.ModelTraceRecord;
import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * profile 플러그인이 보낸 모델 왕복 묶음에서 서명을 확인한 기록만 꺼낸다.
 *
 * <p>계약은 {@code hermes/plugins/fos-ctx/README.md} 의 「모델 왕복을 보낸다」 가 갖는다. 서명은 {@link McpCallContext} 와 같은
 * HMAC-SHA256 이고 key 도 같다. 서명할 글은 {@code v1-model-trace} 다음에 {@link #SIGNED_FIELDS} 의 값을 이 순서로 {@code \n} 하나로
 * 이은 UTF-8 이고, null 은 빈 글이다. 식별자와 수치를 모두 서명하므로 profile 이 다른 실행이나 다른 수치를 꾸며 보낼 수 없다.
 *
 * <p>기록 하나가 틀려도 나머지는 받는다. 버린 수만 로그에 남기고 본문, 토큰 해시, 서명 값은 적지 않는다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ModelTraceBatch {

    /** 한 요청에서 읽는 기록의 수다. 넘는 기록은 읽지 않는다. */
    public static final int MAX_RECORDS = 100;

    static final String VERSION_LINE = "v1-model-trace";
    static final String CALL_KIND = "model_call";
    static final String END_KIND = "model_turn_end";

    private static final List<String> SIGNED_FIELDS = List.of(
        "kind", "root_session_id", "session_id", "turn_id", "request_id", "sequence", "started_at", "ended_at",
        "duration_ms", "input_tokens", "output_tokens", "cache_read_tokens", "reasoning_tokens", "cache_write_tokens",
        "describe_calls", "expected");
    private static final Pattern KEY = Pattern.compile("^[0-9a-f]{64}$");
    /** {@code hermes_session_id} 칸의 길이다. */
    private static final int MAX_SESSION = 128;


    /**
     * @param body 요청 본문을 읽은 JSON
     * @param tokenHash 요청을 인증한 토큰의 SHA-256 소문자 16진수
     * @return 서명을 확인한 기록. 묶음 모양이 틀리면 빈 목록이다
     */
    public static List<ModelTraceRecord> verified(JsonNode body, String tokenHash) {
        List<ModelTraceRecord> records = new ArrayList<>();
        if (tokenHash == null || tokenHash.isBlank() || body == null || !body.isObject()
            || !McpCallContext.isVersionOne(body.get("v"))) {
            log.warn("모델 왕복 묶음을 거절했다 reason=묶음 모양");
            return records;
        }
        JsonNode items = body.get("records");
        if (items == null || !items.isArray()) {
            log.warn("모델 왕복 묶음을 거절했다 reason=records");
            return records;
        }
        int rejected = 0;
        for (int i = 0; i < Math.min(items.size(), MAX_RECORDS); i++) {
            ModelTraceRecord record = record(items.get(i), tokenHash);
            if (record == null) {
                rejected++;
            } else {
                records.add(record);
            }
        }
        if (rejected > 0 || items.size() > MAX_RECORDS) {
            log.warn("모델 왕복 일부를 버렸다 rejected={} overflow={}", rejected, Math.max(0, items.size() - MAX_RECORDS));
        }
        return records;
    }


    private static ModelTraceRecord record(JsonNode item, String tokenHash) {
        if (item == null || !item.isObject() || !signed(item, tokenHash)) {
            return null;
        }
        String kind = text(item, "kind");
        boolean end = END_KIND.equals(kind);
        if (!end && !CALL_KIND.equals(kind)) {
            return null;
        }
        String root = text(item, "root_session_id");
        String session = text(item, "session_id");
        String turn = text(item, "turn_id");
        String request = text(item, "request_id");
        Long sequence = number(item, "sequence");
        Long expected = number(item, "expected");
        Long started = number(item, "started_at");
        if (!session(root) || !session(session) || !key(turn) || started == null || started <= 0) {
            return null;
        }
        boolean shaped = end
            ? request == null && sequence == null && expected != null && expected <= Integer.MAX_VALUE
            : key(request) && sequence != null && sequence >= 1 && sequence <= Integer.MAX_VALUE && expected == null;
        if (!shaped) {
            return null;
        }
        Long ended = number(item, "ended_at");
        Long describes = number(item, "describe_calls");
        if (describes != null && describes > Integer.MAX_VALUE) {
            return null;
        }
        Instant occurred = Instant.ofEpochMilli(ended != null && ended > 0 ? ended : started);
        ModelTraceFacts facts = new ModelTraceFacts(
            session,
            turn,
            end ? null : request,
            end,
            end ? null : sequence.intValue(),
            end ? expected.intValue() : null,
            number(item, "duration_ms"),
            number(item, "input_tokens"),
            number(item, "output_tokens"),
            number(item, "cache_read_tokens"),
            new ModelCallExtras(number(item, "reasoning_tokens"), number(item, "cache_write_tokens"),
                describes == null ? null : describes.intValue()),
            occurred);
        return new ModelTraceRecord(root, Instant.ofEpochMilli(started), facts);
    }


    private static boolean signed(JsonNode item, String tokenHash) {
        String signature = text(item, "sig");
        if (signature == null || !McpCallContext.SIGNATURE.matcher(signature).matches()) {
            return false;
        }
        List<String> lines = new ArrayList<>();
        lines.add(VERSION_LINE);
        for (String name : SIGNED_FIELDS) {
            String value = signedValue(item.get(name));
            if (value == null) {
                return false;
            }
            lines.add(value);
        }
        byte[] expected = McpCallContext.hmac(tokenHash, String.join("\n", lines));
        return MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature));
    }


    /** 서명할 글의 한 줄이다. 없거나 null 이면 빈 글, 글이면 그대로, 정수면 10진수다. 그 밖의 모양은 null 로 거절한다. */
    private static String signedValue(JsonNode value) {
        if (value == null || value.isNull()) {
            return "";
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            return Long.toString(value.asLong());
        }
        return null;
    }


    /** 음수가 아닌 정수 칸이다. 없거나 null 이면 null 이다. 서명이 정수만 받으므로 모양은 이미 맞다. */
    private static Long number(JsonNode item, String keyName) {
        JsonNode value = item.get(keyName);
        if (value == null || !value.isIntegralNumber() || value.asLong() < 0) {
            return null;
        }
        return value.asLong();
    }


    private static String text(JsonNode item, String keyName) {
        JsonNode value = item.get(keyName);
        return value != null && value.isString() ? value.asString() : null;
    }


    private static boolean session(String value) {
        return value != null && !value.isBlank() && value.length() <= MAX_SESSION;
    }


    private static boolean key(String value) {
        return value != null && KEY.matcher(value).matches();
    }
}
