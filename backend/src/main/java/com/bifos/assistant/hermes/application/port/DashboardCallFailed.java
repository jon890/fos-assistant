package com.bifos.assistant.hermes.application.port;

import java.util.Locale;

/**
 * 대시보드 plugin 호출이 실패한 까닭이다. 설치, 목록, 도구 목록, 금고, 환경 값 호출이 이 예외로 끝난다.
 *
 * <p>요청에 칸 값과 금고 열쇠가 실리므로 원격 오류 본문과 cause 를 담지 않는다. 메시지에는 비밀이 아닌 까닭만 둔다. HTTP 상태,
 * 시간 초과, 연결 실패와 그 예외 종류, 응답에서 틀린 칸의 이름이 여기 든다. 받는 쪽은 {@link #describe} 로 로그에 남긴다.
 *
 * <p>{@link IllegalStateException} 을 넓혀 이 예외 전에 원문 없는 {@link IllegalStateException} 을 잡던 곳이 그대로 잡는다.
 */
public class DashboardCallFailed extends IllegalStateException {
    private final Reason reason;
    private final Integer status;


    private DashboardCallFailed(Reason reason, Integer status, String detail) {
        super(message(reason, status, detail));
        this.reason = reason;
        this.status = status;
    }


    /** 대시보드가 성공이 아닌 상태로 답했다. */
    public static DashboardCallFailed httpStatus(int status) {
        return new DashboardCallFailed(Reason.HTTP_STATUS, status, null);
    }


    /** 읽기나 연결 시간 한도를 넘었다. */
    public static DashboardCallFailed timeout() {
        return new DashboardCallFailed(Reason.TIMEOUT, null, null);
    }


    /** 대시보드에 닿지 못했다. {@code kind} 는 바닥 예외의 클래스 이름이다. */
    public static DashboardCallFailed transport(String kind) {
        return new DashboardCallFailed(Reason.TRANSPORT, null, kind == null ? null : "kind=" + kind);
    }


    /** 성공 응답에 본문이 없었다. */
    public static DashboardCallFailed emptyBody() {
        return new DashboardCallFailed(Reason.EMPTY_BODY, null, null);
    }


    /** 응답 모양이 약속과 다르다. {@code field} 는 틀린 칸 이름이고 값은 담지 않는다. */
    public static DashboardCallFailed malformed(String field) {
        return new DashboardCallFailed(Reason.MALFORMED, null, field == null ? null : "field=" + field);
    }


    public Reason reason() {
        return reason;
    }


    /** {@link Reason#HTTP_STATUS} 일 때만 값이 있다. */
    public Integer status() {
        return status;
    }


    /**
     * 로그에 남길 예외 설명이다. 이 예외면 까닭이 든 메시지를, 아니면 클래스 이름만 돌려준다. 다른 예외의 메시지에는 칸 값이 섞일 수 있어
     * 적지 않는다.
     */
    public static String describe(Throwable ex) {
        if (ex instanceof DashboardCallFailed failed) {
            return failed.getMessage();
        }
        return ex.getClass().getSimpleName();
    }


    private static String message(Reason reason, Integer status, String detail) {
        StringBuilder text = new StringBuilder("DashboardCallFailed reason=").append(reason.name().toLowerCase(Locale.ROOT));
        if (status != null) {
            text.append(" status=").append(status);
        }
        if (detail != null) {
            text.append(' ').append(detail);
        }
        return text.toString();
    }


    /** 실패의 갈래다. */
    public enum Reason {
        HTTP_STATUS,
        TIMEOUT,
        TRANSPORT,
        EMPTY_BODY,
        MALFORMED
    }
}
