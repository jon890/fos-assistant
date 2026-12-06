package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** fos-ctx가 보낸 호출 순번 또는 턴 종료. 모델 응답이나 요청 본문을 받지 않는다. */
public record ModelCallNotice(
    @JsonProperty("root_session_id") String rootSessionId,
    @JsonProperty("session_id") String sessionId,
    @JsonProperty("turn_id") String turnId,
    @JsonProperty("observed_at") Long observedAt,
    Integer sequence,
    Integer expected,
    String sig) {


    public static final String PATH = "/internal/hermes/quality-model-calls";
    private static final String VERSION = "v1-quality-model-calls";
    private static final Pattern SESSION = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");
    private static final int MAX_CALLS = 10_000;

    public boolean verifiedWith(String tokenHash) {
        if (RunSession.qualityRunOf(rootSessionId) == null || sessionId == null || !SESSION.matcher(sessionId).matches()
            || turnId == null || !HEX.matcher(turnId).matches() || sig == null || !HEX.matcher(sig).matches()
            || observedAt == null || observedAt <= 0 || sequence == null || sequence < 0 || sequence > MAX_CALLS) {
            return false;
        }
        if (sequence == 0 ? expected == null || expected < 0 || expected > MAX_CALLS : expected != null) {
            return false;
        }
        String message = String.join("\n", VERSION, rootSessionId, sessionId, turnId, observedAt.toString(), sequence.toString(),
            expected == null ? "" : expected.toString());
        return MessageDigest.isEqual(McpCallContext.hmac(tokenHash, message), HexFormat.of().parseHex(sig));
    }
}
