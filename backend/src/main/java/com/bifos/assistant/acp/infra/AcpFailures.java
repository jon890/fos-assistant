package com.bifos.assistant.acp.infra;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그에 남길 예외 요약을 만든다. 메시지는 넣지 않는다.
 *
 * <p>ACP 오류의 메시지는 런타임이 쓴 글이고, 그 밖의 예외 메시지에도 런타임이 보낸 내용이 섞일 수 있다. 대신 원인 사슬의 클래스와 첫
 * 앱 프레임(파일:줄), 런타임이 답한 JSON-RPC 오류 코드를 남겨 어디서 무엇이 실패했는지 찾게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AcpFailures {

    private static final String APP_PACKAGE = "com.bifos.assistant.";
    /** 원인 사슬을 따라가는 최대 깊이다. 순환한 사슬에서도 멈추게 한다. */
    private static final int MAX_DEPTH = 8;


    /** 예: {@code AcpException(code=-32000)@AcpConnection.java:125 <- IOException} */
    static String summary(Throwable failure) {
        if (failure == null) {
            return "none";
        }
        List<String> parts = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = failure; current != null && parts.size() < MAX_DEPTH && seen.add(current);
            current = current.getCause()) {
            parts.add(part(current));
        }
        return String.join(" <- ", parts);
    }


    private static String part(Throwable failure) {
        StringBuilder part = new StringBuilder(failure.getClass().getSimpleName());
        if (failure instanceof AcpException acp && acp.getCode() != null) {
            part.append("(code=").append(acp.getCode()).append(')');
        }
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (frame.getClassName().startsWith(APP_PACKAGE)) {
                part.append('@').append(frame.getFileName()).append(':').append(frame.getLineNumber());
                break;
            }
        }
        return part.toString();
    }
}
