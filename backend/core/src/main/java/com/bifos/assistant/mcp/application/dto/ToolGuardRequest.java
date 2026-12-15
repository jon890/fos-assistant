package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * profile 플러그인이 안전 목록 밖의 도구 호출 전에 보낸 도구 판정 요청 본문에서 서명을 확인한 값이다(ADR-20261105 / event-watch).
 *
 * <p>계약은 {@code hermes/plugins/fos-ctx/README.md} 의 「도구 판정」 이 갖는다. 서명은 {@link McpCallContext} 와 같은 HMAC-SHA256 이고
 * key 도 같다. v1 의 서명할 글은 {@code v1-tool-guard}, {@code hermes_tool}, {@code root_session_id}, {@code session_id},
 * {@code tool_call_id} 를 이 순서로 {@code \n} 하나로 이은 UTF-8 이다. v2 는 셸 계열 호출이 인자를 함께 보내는 버전이다. 첫 줄이
 * {@code v2-tool-guard} 이고 뒤에 {@code args} 글의 SHA-256, 전체 바이트 수, 전체 SHA-256 을 더한다(뒤의 둘은 자르지 않았으면 빈 글).
 * 받은 글을 다시 직렬화하지 않고 해시한다. 판정은 session 과 도구 이름으로만 하고 인자는 작업 기록의 원문으로만 쓴다(설계
 * open-agent-tools 「셸 명령 원문의 전달」). 셸 밖 도구는 v1 을 쓴다. 셸 계열 도구의 v1 질의는 판정이 막는다.
 *
 * <p>어떤 이유로 거절하든 밖에는 {@link ErrorCode#TOOL_GUARD_REJECTED} 하나만 보인다. 이유는 서버 로그에만 남기고 토큰 해시와 서명
 * 값과 본문은 로그에 적지 않는다.
 *
 * @param rootSessionId 호출한 session 의 {@code parent_session_id} 사슬에서 처음 session
 * @param sessionId 그 도구를 부른 session
 * @param toolCallId 그 도구 호출의 id
 * @param hermesTool hook 이 받은 등록 이름
 * @param args fos-ctx 가 한 번 직렬화한 인자 글. 64 KiB 를 넘었으면 그 앞부분이다. v1 이면 null 이다
 * @param argsBytes 인자 전체의 UTF-8 바이트 수. 자르지 않았거나 v1 이면 null 이다
 * @param argsSha256 인자 전체의 SHA-256. {@code argsBytes} 와 함께 있거나 함께 없다
 */
@Slf4j
public record ToolGuardRequest(
    String rootSessionId, String sessionId, String toolCallId, String hermesTool, String args, Long argsBytes, String argsSha256) {


    private static final String VERSION_LINE = "v1-tool-guard";
    private static final String VERSION_TWO_LINE = "v2-tool-guard";
    private static final int MAX_ID_CHARS = 128;
    /** 인자 글의 상한이다. fos-ctx 는 넘는 인자를 앞부분과 길이, 해시로 보낸다. */
    public static final int MAX_ARGS_BYTES = 64 * 1024;

    /**
     * @param body 요청 본문을 읽은 JSON
     * @param tokenHash 요청을 인증한 토큰의 SHA-256 소문자 16진수
     * @throws ApiException {@link ErrorCode#TOOL_GUARD_REJECTED}. 모양이 틀리거나 서명이 맞지 않을 때
     */
    public static ToolGuardRequest verify(JsonNode body, String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            throw reject("요청에 토큰 해시가 없다");
        }
        if (body == null || !body.isObject()) {
            throw reject("본문이 객체가 아니다");
        }
        boolean versionTwo = isVersionTwo(body.get("v"));
        if (!versionTwo && !McpCallContext.isVersionOne(body.get("v"))) {
            throw reject("v 가 정수 1 이나 2 가 아니다");
        }
        String rootSessionId = requireId(body, "root_session_id");
        String sessionId = requireId(body, "session_id");
        String toolCallId = requireId(body, "tool_call_id");
        String hermesTool = requireId(body, "hermes_tool");
        String signature = requireId(body, "sig");
        if (!McpCallContext.SIGNATURE.matcher(signature).matches()) {
            throw reject("서명이 소문자 16진수 64자가 아니다");
        }
        String args = versionTwo ? requireArgs(body) : null;
        Long argsBytes = versionTwo ? optionalBytes(body) : null;
        String argsSha256 = versionTwo ? optionalHash(body) : null;
        if ((argsBytes == null) != (argsSha256 == null)) {
            throw reject("args_bytes 와 args_sha256 가 함께 있지 않다");
        }
        String signed = versionTwo
            ? String.join("\n", VERSION_TWO_LINE, hermesTool, rootSessionId, sessionId, toolCallId, Sha256.hex(args),
                argsBytes == null ? "" : argsBytes.toString(), argsSha256 == null ? "" : argsSha256)
            : String.join("\n", VERSION_LINE, hermesTool, rootSessionId, sessionId, toolCallId);
        byte[] expected = McpCallContext.hmac(tokenHash, signed);
        if (!MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature))) {
            throw reject("서명이 맞지 않는다");
        }
        return new ToolGuardRequest(rootSessionId, sessionId, toolCallId, hermesTool, args, argsBytes, argsSha256);
    }


    private static boolean isVersionTwo(JsonNode version) {
        return version != null && version.isIntegralNumber() && version.canConvertToLong() && version.longValue() == 2L;
    }


    private static String requireArgs(JsonNode body) {
        JsonNode value = body.get("args");
        if (value == null || !value.isString()) {
            throw reject("args 가 없거나 문자열이 아니다");
        }
        if (value.asString().getBytes(StandardCharsets.UTF_8).length > MAX_ARGS_BYTES) {
            throw reject("args 가 받는 길이를 넘는다");
        }
        return value.asString();
    }


    private static Long optionalBytes(JsonNode body) {
        JsonNode value = body.get("args_bytes");
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= MAX_ARGS_BYTES) {
            throw reject("args_bytes 가 상한을 넘는 정수가 아니다");
        }
        return value.longValue();
    }


    private static String optionalHash(JsonNode body) {
        JsonNode value = body.get("args_sha256");
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString() || !McpCallContext.SIGNATURE.matcher(value.asString()).matches()) {
            throw reject("args_sha256 가 소문자 16진수 64자가 아니다");
        }
        return value.asString();
    }


    private static String requireId(JsonNode body, String key) {
        JsonNode value = body.get(key);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw reject(key + " 가 없거나 비었거나 문자열이 아니다");
        }
        if (value.asString().length() > MAX_ID_CHARS) {
            throw reject(key + " 가 받는 길이를 넘는다");
        }
        return value.asString();
    }


    /** 이유는 로그에만 남긴다. 밖으로 나가는 문구는 이유를 가리지 않고 같다. */
    private static ApiException reject(String reason) {
        log.warn("도구 판정 요청 본문을 거절했다 reason={}", reason);
        return new ApiException(ErrorCode.TOOL_GUARD_REJECTED, "tool guard request is rejected");
    }
}
