package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;

/**
 * MCP 도구 호출 하나를 서버 로그로 실행과 도구 호출까지 따라갈 수 있게 한다.
 *
 * <p>요청자를 정하면 {@value #EXECUTION_ID} 와 {@value #TOOL_CALL_ID} 를 MDC 에 넣는다. 그 요청에서 찍는 로그(예외 포함)가 이 칸을 갖는다.
 * 지우는 것은 요청이 끝날 때 {@code RequestIdFilter} 가 한다. 인자 오류로 답하면 WARN 한 줄을 남긴다.
 *
 * <p>로그에는 인자 값, 대화 본문, 사용자 번호, 대화 번호를 넣지 않는다. 인자는 키 이름만 남기고, 키 이름과 도구 이름과 도구 호출 번호는 영문
 * 모양과 길이를 확인한 것만 남긴다. 모델이 지어낸 키에 자유 글이 들어와도 로그로 가지 않는다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class McpCallLog {
    static final String EXECUTION_ID = "execution_id";
    static final String TOOL_CALL_ID = "tool_call_id";
    /** 한 줄에 남기는 인자 키의 수다. 넘는 키는 {@code +N} 으로 센다. */
    static final int KEY_LIMIT = 20;
    /** 모양이 맞지 않는 키 대신 남기는 표시다. */
    static final String UNREADABLE_KEY = "?";
    private static final Pattern KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    /** 도구 이름과 도구 호출 번호의 모양이다. 실행 기록의 도구 이름 칸(128자)과 같다. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");


    /** 이 요청의 로그에 실행 번호와 도구 호출 번호를 붙인다. */
    static void bind(McpCaller caller) {
        if (caller.executionId() != null) {
            MDC.put(EXECUTION_ID, String.valueOf(caller.executionId()));
        }
        String toolCallId = caller.context().toolCallId();
        if (toolCallId != null && NAME.matcher(toolCallId).matches()) {
            MDC.put(TOOL_CALL_ID, toolCallId);
        }
    }


    /**
     * 인자 오류 답이면 WARN 한 줄을 남긴다. 실행 번호와 도구 호출 번호는 MDC 칸으로 함께 나간다.
     *
     * @param params {@code tools/call} 의 {@code params}. 도구 이름과 인자 키만 읽는다
     * @param body handler 의 답
     */
    static void rejected(JsonNode params, Map<String, Object> body) {
        McpRpc.invalidParamsReason(body).ifPresent(reason -> {
            String tool = safeName(params.get("name"));
            String keys = argumentKeys(params.get("arguments"));
            log.atWarn()
                .addKeyValue("tool_name", tool)
                .addKeyValue("argument_keys", keys)
                .addKeyValue("reject_reason", reason)
                .log("MCP 도구 인자를 거절했다 tool={} executionId={} toolCallId={} argumentKeys={} reason={}",
                    tool, MDC.get(EXECUTION_ID), MDC.get(TOOL_CALL_ID), keys, reason);
        });
    }


    /**
     * 인자의 키 이름을 받은 순서대로 쉼표로 잇는다. {@code _fos_ctx} 는 뺀다. 객체가 아니면 빈 글이다.
     * 모양이 맞지 않는 키는 {@value #UNREADABLE_KEY} 로, {@value #KEY_LIMIT} 개를 넘는 키는 끝에 {@code +N} 으로 남긴다.
     */
    static String argumentKeys(JsonNode arguments) {
        if (arguments == null || !arguments.isObject()) {
            return "";
        }
        List<String> keys = new ArrayList<>();
        int over = 0;
        for (String key : arguments.propertyNames()) {
            if (McpCallContext.FIELD.equals(key)) {
                continue;
            }
            if (keys.size() == KEY_LIMIT) {
                over++;
                continue;
            }
            keys.add(KEY.matcher(key).matches() ? key : UNREADABLE_KEY);
        }
        if (over > 0) {
            keys.add("+" + over);
        }
        return String.join(",", keys);
    }


    /** 예외 원문과 원인 예외에는 입력값이 섞일 수 있어 예상 밖 예외는 클래스 이름과 스택 프레임만 남긴다. */
    static void failed(JsonNode params, RuntimeException failure) {
        String tool = safeName(params.get("name"));
        if (failure instanceof ApiException api) {
            log.warn("MCP 도구 호출 실패 tool={} executionId={} toolCallId={} code={}",
                tool, MDC.get(EXECUTION_ID), MDC.get(TOOL_CALL_ID), api.code());
            return;
        }
        log.error("MCP 도구 호출 실패 tool={} executionId={} toolCallId={} kind={} causes={} stack={}",
            tool, MDC.get(EXECUTION_ID), MDC.get(TOOL_CALL_ID), failure.getClass().getSimpleName(), causeNames(failure),
            Arrays.toString(failure.getStackTrace()));
    }


    private static String causeNames(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        List<String> names = new ArrayList<>();
        for (Throwable cause = failure.getCause(); cause != null && seen.add(cause); cause = cause.getCause()) {
            names.add(cause.getClass().getSimpleName());
        }
        return String.join(">", names);
    }


    private static String safeName(JsonNode name) {
        return name != null && name.isString() && NAME.matcher(name.asString()).matches() ? name.asString() : UNREADABLE_KEY;
    }
}
