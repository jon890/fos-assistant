package com.bifos.assistant.hermes.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 카탈로그의 {@code unknown_errors} 다. 커넥터가 {@code outcome_unknown} 으로 선언한 코드와 그 재시도 식별자 칸 이름이다.
 *
 * <p>Control Plane 은 실행 경로의 504 본문을 형식만이 아니라 이 선언과도 대조한다. 대시보드 plugin 이 선언하지 않은 코드나 칸을
 * 실어도 에이전트 입력에 가지 않는다.
 *
 * @param retryKeys 코드마다 선언한 재시도 식별자 칸 이름. 선언하지 않은 코드는 빈 글이다
 * @param readable 선언을 읽었는가. 읽지 못했으면 어느 코드가 결과 모름인지 알 수 없다
 */
public record ConnectorUnknownErrors(Map<String, String> retryKeys, Set<String> upstreamCodes, boolean readable) {


    /** 선언이 없다. 옛 대시보드 plugin 의 카탈로그이거나 칸의 모양이 틀렸다. 어느 코드도 받지 않는다. */
    public static final ConnectorUnknownErrors NONE = new ConnectorUnknownErrors(Map.of(), Set.of(), false);

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    /** 도구가 돌기 전에 인자를 거절한 실패에 hook 이 붙이는 종류다. */
    private static final String INVALID_PARAMS = "invalid_params";

    private static final Pattern RETRY_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,31}");

    public ConnectorUnknownErrors(Map<String, String> retryKeys) {
        this(retryKeys, Set.of(), true);
    }


    public ConnectorUnknownErrors {
        retryKeys = Map.copyOf(retryKeys);
        upstreamCodes = Set.copyOf(upstreamCodes);
    }


    /** 칸이 없거나 모양이 틀리면 {@link #NONE} 이다. 칸 하나가 틀려도 커넥터를 카탈로그에서 빼지 않는다. */
    public static ConnectorUnknownErrors read(JsonNode declared) {
        if (declared == null || !declared.isObject()) {
            return NONE;
        }
        Map<String, String> keys = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : declared.properties()) {
            JsonNode key = entry.getValue();
            boolean readable = CODE.matcher(entry.getKey()).matches()
                && (key.isNull() || key.isString() && RETRY_KEY.matcher(key.asString()).matches());
            if (!readable) {
                return NONE;
            }
            keys.put(entry.getKey(), key.isNull() ? "" : key.asString());
        }
        return new ConnectorUnknownErrors(keys);
    }


    /**
     * 실행 기록 hook 이 고른 오류 종류로 보아 쓰기가 되지 않은 것이 분명한가. 플러그인이 선언한 코드 가운데 결과 모름이 아닌 것과 인자 거절({@code
     * invalid_params})만 그렇다. 쓰기를 보낸 뒤 답을 받지 못한 호출은 플러그인이 결과 모름으로 선언한 코드로, Hermes 가 기다리다 끊은 호출은 {@code tool_error} 나 예외
     * 이름으로 온다. 플러그인의 선언을 읽지 못했으면 어느 코드가 결과 모름인지 몰라 됐는지 알 수 없다.
     */
    public boolean certainFailure(String errorType) {
        if (errorType == null) {
            return false;
        }
        return INVALID_PARAMS.equals(errorType) || readable && CODE.matcher(errorType).matches() && !retryKeys.containsKey(errorType);
    }


    public ConnectorUnknownErrors withUpstreamCodes(JsonNode declared) {
        Set<String> codes = new HashSet<>();
        if (declared != null && declared.isArray()) {
            for (JsonNode code : declared) {
                if (!code.isString() || !CODE.matcher(code.stringValue()).matches()) {
                    return this;
                }
                codes.add(code.stringValue());
            }
        }
        return new ConnectorUnknownErrors(retryKeys, codes, readable);
    }


    /** 승인된 실행의 실패 상세에서 선언한 외부 글만 남긴다. */
    public CallResult admitUpstream(CallResult result) {
        if (result == null || result.detail() == null || upstreamCodes.contains(result.detail().code())) {
            return result;
        }
        return new CallResult(result.result(), result.error(), result.detail().withoutUpstream(), result.readOnly());
    }


    /**
     * 받은 코드와 식별자를 선언과 대조한다. 선언하지 않은 코드면 빈 값이고, 식별자 칸 이름이 선언과 다르면 식별자만 버린다.
     */
    public Optional<ConnectorUnknownDetail> admit(ConnectorUnknownDetail received) {
        String declaredKey = retryKeys.get(received.code());
        if (declaredKey == null) {
            return Optional.empty();
        }
        boolean matches = declaredKey.equals(received.retryKey());
        return Optional.of(new ConnectorUnknownDetail(received.code(), matches ? received.retryKey() : null,
            matches ? received.retryValue() : null, upstreamCodes.contains(received.code()) ? received.upstream() : null));
    }
}
