package com.bifos.assistant.shared.error;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.web.client.RestClientResponseException;

/**
 * 예외를 로그에 남길 수 있는 한 줄 요약으로 바꾼다.
 *
 * <p>예외 메시지는 넣지 않는다. Hermes 응답 본문이나 토큰이 메시지에 섞여 들어올 수 있다. 대신 원인을 찾는 데 쓰는 비밀이
 * 아닌 값만 넣는다. 예외 사슬의 클래스 이름, HTTP 상태, {@link ApiException} 의 오류 코드, 우리 코드에서 실패에 가장
 * 가까운 프레임이다.
 *
 * <p>예: {@code ApiException(HERMES_UNAVAILABLE) <- HttpServerErrorException$BadGateway(status=502) at
 * HttpHermesClient.start(HttpHermesClient.java:120)}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FailureCause {

    /** 앱 프레임을 고를 때 보는 패키지다. */
    private static final String APP_PACKAGE = "com.bifos.assistant.";
    /** 사슬을 이만큼만 따라간다. 순환하거나 아주 깊은 사슬도 한 줄로 끝낸다. */
    private static final int MAX_DEPTH = 8;


    /** {@code failure} 와 그 원인 사슬을 바깥부터 {@code <-} 로 잇고, 찾으면 첫 앱 프레임을 붙인다. */
    public static String summarize(Throwable failure) {
        if (failure == null) {
            return "none";
        }
        List<Throwable> chain = chainOf(failure);
        StringBuilder summary = new StringBuilder();
        for (Throwable link : chain) {
            if (!summary.isEmpty()) {
                summary.append(" <- ");
            }
            summary.append(describe(link));
        }
        StackTraceElement frame = firstAppFrame(chain);
        if (frame != null) {
            summary.append(" at ").append(frameOf(frame));
        }
        return summary.toString();
    }


    private static List<Throwable> chainOf(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> chain = new ArrayList<>();
        for (Throwable link = failure; link != null && chain.size() < MAX_DEPTH && seen.add(link); link = link.getCause()) {
            chain.add(link);
        }
        return chain;
    }


    private static String describe(Throwable link) {
        String name = withoutPackage(link.getClass().getName());
        if (link instanceof ApiException api) {
            return name + "(" + api.code().name() + ")";
        }
        if (link instanceof RestClientResponseException response) {
            return name + "(status=" + response.getStatusCode().value() + ")";
        }
        return name;
    }


    /**
     * 가장 안쪽 원인부터 바깥으로 보며 처음 만나는 앱 프레임을 고른다.
     *
     * <p>안쪽 원인의 스택이 실패가 난 자리에 가장 가깝다. 다른 스레드에서 만든 원인처럼 앱 프레임이 없으면 바깥 예외로 간다.
     */
    private static StackTraceElement firstAppFrame(List<Throwable> chain) {
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (StackTraceElement frame : chain.get(i).getStackTrace()) {
                if (frame.getClassName().startsWith(APP_PACKAGE)) {
                    return frame;
                }
            }
        }
        return null;
    }


    private static String frameOf(StackTraceElement frame) {
        String place = frame.getFileName() == null
            ? "Unknown Source"
            : frame.getFileName() + ":" + frame.getLineNumber();
        return withoutPackage(frame.getClassName()) + "." + frame.getMethodName() + "(" + place + ")";
    }


    private static String withoutPackage(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}
