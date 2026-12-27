package com.bifos.assistant.browser.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeoutException;

/**
 * CDP 연결이나 명령이 실패한 까닭과 그 명령 이름이다. 로그에서 시간 초과, 연결 닫힘, 붙기 실패, 탭 렌더러 종료를 나누려고 둔다.
 *
 * <p>메시지와 {@link #describe(Throwable)} 에는 종류와 CDP 명령 이름, 오류 번호만 넣는다. 명령 인자, 주소, 화면 글은 넣지 않는다.
 */
public final class ScreenFailure extends IllegalStateException {

    /** 원인 사슬을 따라 내려가는 깊이의 상한이다. */
    private static final int MAX_DEPTH = 10;


    /** 실패한 까닭이다. */
    public enum Kind {
        /** 정한 시간 안에 명령 응답이 없었다. */
        TIMEOUT,
        /** 연결이 닫혔다. 상대가 끊었거나 이쪽이 닫았다. */
        CLOSED,
        /** 탭의 렌더러가 죽었다(CDP {@code Inspector.targetCrashed}). 메모리 부족으로 죽는 일이 많다. */
        CRASHED,
        /** WebSocket 연결을 붙이지 못했다. */
        CONNECT,
        /** 명령을 보내지 못했다. */
        SEND,
        /** CDP 가 오류로 답했다. */
        ERROR
    }


    private final Kind kind;
    /** 실패한 CDP 명령 이름이다. 붙기 실패처럼 명령이 없으면 빈 글이다. */
    private final String method;


    public ScreenFailure(Kind kind, String method) {
        this(kind, method, null, null);
    }


    public ScreenFailure(Kind kind, String method, String detail, Throwable cause) {
        super(message(kind, method, detail), cause);
        this.kind = kind;
        this.method = method == null ? "" : method;
    }


    public Kind kind() {
        return kind;
    }


    public String method() {
        return method;
    }


    /** 원인 사슬에 탭 렌더러가 죽은 실패가 있는가. */
    public static boolean crashed(Throwable error) {
        ScreenFailure failure = find(error);
        return failure != null && failure.kind == Kind.CRASHED;
    }


    /** 원인 사슬에 있는 이 실패의 종류다. 없으면 빈 값이다. */
    public static Optional<Kind> kindOf(Throwable error) {
        return Optional.ofNullable(find(error)).map(ScreenFailure::kind);
    }


    /**
     * 로그에 남길 한 줄이다. 원인 사슬에서 이 실패를 찾아 {@code cdp=timeout method=Runtime.evaluate} 꼴로 쓴다. 없으면 사슬 맨 아래 예외의
     * 이름을 {@code cdp=none cause=HttpTimeoutException} 꼴로 쓴다. 예외 메시지는 넣지 않는다.
     */
    public static String describe(Throwable error) {
        ScreenFailure failure = find(error);
        if (failure != null) {
            String text = "cdp=" + failure.kind.name().toLowerCase(Locale.ROOT) + (failure.method.isEmpty() ? "" : " method=" + failure.method);
            return failure.getCause() == null ? text : text + " cause=" + failure.getCause().getClass().getSimpleName();
        }
        Throwable root = error;
        for (int depth = 0; root != null && root.getCause() != null && depth < MAX_DEPTH; depth++) {
            root = root.getCause();
        }
        if (root instanceof TimeoutException) {
            return "cdp=timeout";
        }
        return "cdp=none cause=" + (root == null ? "none" : root.getClass().getSimpleName());
    }


    private static ScreenFailure find(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            if (current instanceof ScreenFailure failure) {
                return failure;
            }
            current = current.getCause();
        }
        return null;
    }


    private static String message(Kind kind, String method, String detail) {
        return "cdp " + kind.name().toLowerCase(Locale.ROOT) + (method == null || method.isEmpty() ? "" : " " + method)
            + (detail == null ? "" : " " + detail);
    }
}
