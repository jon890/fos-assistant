package com.bifos.assistant.browser.service.application.support;

import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 서비스에 보낸 동작마다 서버 로그 한 줄을 남긴다(docs/features/browser/browser-service/design.md 의 「동작 기록」).
 *
 * <p>여러 사람의 방문 기록이 한 로그에 섞이지 않게 사이트 이름을 넣지 않는다. 사이트는 실행 번호로 실행 기록에서 찾는다. 주소, 화면 글, 넣은 글,
 * 쿠키도 받지 않는다. 서비스가 보낸 원인 code 와 종류는 낱말 하나의 모양일 때만 남긴다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserActionLog {

    /** MCP 호출이 MDC 에 넣는 실행 번호의 칸이다. */
    private static final String EXECUTION_ID = "execution_id";
    private static final String UNREACHABLE = "unreachable";
    /** 모양이 맞지 않는 값 대신 남기는 표시다. */
    private static final String UNREADABLE = "?";
    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");


    /**
     * 요청 하나의 결과를 남긴다.
     *
     * @param startedNanos 보내기 시작한 {@link System#nanoTime()}
     */
    public static void replied(ServiceOperation operation, String caller, long startedNanos, ServiceReply reply) {
        switch (reply) {
            case ServiceReply.Ok ok -> write(operation, caller, startedNanos, null, steps(operation, ok.result()), dialog(ok.result()));
            case ServiceReply.Failed failed -> write(operation, caller, startedNanos, word(failed.code()), null,
                failed.body().path("kind").isString() ? word(failed.body().path("kind").asString()) : null);
            case ServiceReply.Unreachable unreachable -> write(operation, caller, startedNanos, UNREACHABLE, null, null);
        }
    }


    /** 이어 두는 연결을 열었다. */
    public static void opened(ServiceOperation operation, String caller, long startedNanos) {
        write(operation, caller, startedNanos, null, null, "open");
    }


    /** 이어 두는 연결을 열지 못했다. */
    public static void refused(ServiceOperation operation, String caller, long startedNanos, Throwable failure) {
        Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
        write(operation, caller, startedNanos, UNREACHABLE, null, cause.getClass().getSimpleName());
    }


    /** 이어 둔 연결을 까닭을 알고 닫았다. 쓸 수 있게 되기 전에 닫았으면 실패로 남긴다. */
    public static void closed(ServiceOperation operation, String caller, long startedNanos, boolean ready, String reason) {
        write(operation, caller, startedNanos, ready ? null : "not_connected", null, word(reason));
    }


    /** 이어 둔 연결을 까닭을 모르고 잃었다. */
    public static void lost(ServiceOperation operation, String caller, long startedNanos) {
        write(operation, caller, startedNanos, "connection_lost", null, null);
    }


    private static void write(ServiceOperation operation, String caller, long startedNanos, String code, Integer steps, String kind) {
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        String result = code == null ? "ok" : "failed";
        log.atInfo()
            .addKeyValue("op", operation.operationName())
            .addKeyValue("caller", caller)
            .addKeyValue("ms", millis)
            .addKeyValue("result", result)
            .addKeyValue("code", code)
            .addKeyValue("steps", steps)
            .addKeyValue("kind", kind)
            .log("browser action op={} caller={} ms={} result={} code={} steps={} kind={} executionId={}",
                operation.operationName(), caller, millis, result, code, steps, kind, MDC.get(EXECUTION_ID));
    }


    /** 조작이 실제로 한 단계 수다. 여는 항목 누르기는 눌렀으면 한 단계다. 그 밖의 동작은 비운다. */
    private static Integer steps(ServiceOperation operation, JsonNode result) {
        return switch (operation) {
            case SCREEN_ACT -> result.path("done").asInt(0);
            case SCREEN_ENTRY -> result.path("clicked").asBoolean(false) ? 1 : 0;
            default -> null;
        };
    }


    /** 성공으로 답했지만 사이트가 띄운 창 때문에 멈췄으면 {@code dialog}, 창에 답했으면 그 창의 종류다. */
    private static String dialog(JsonNode result) {
        JsonNode answered = result.path("answered").path("kind");
        return answered.isString() ? word(answered.asString()) : result.has("dialog") ? "dialog" : null;
    }


    private static String word(String value) {
        return WORD.matcher(value).matches() ? value : UNREADABLE;
    }
}
