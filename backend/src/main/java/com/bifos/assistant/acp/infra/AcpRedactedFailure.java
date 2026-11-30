package com.bifos.assistant.acp.infra;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * 원인 사슬을 메시지 없이 옮긴 사본이다. {@code ApiException} 에 원인으로 잇는다.
 *
 * <p>ACP 오류의 메시지는 런타임이 쓴 글이다. 원래 예외를 그대로 이으면 받는 쪽이 스택 트레이스를 찍을 때 그 글이 로그로 나간다. 사본은
 * 메시지 자리에 원래 클래스와 JSON-RPC 오류 코드만 두고, 스택 프레임은 그대로 옮겨 어디서 실패했는지는 남긴다.
 */
final class AcpRedactedFailure extends RuntimeException {

    private static final long serialVersionUID = 1L;
    /** 원인 사슬을 따라가는 최대 깊이다. 순환한 사슬에서도 멈추게 한다. */
    private static final int MAX_DEPTH = 8;


    private AcpRedactedFailure(Throwable original, AcpRedactedFailure cause) {
        super(label(original), cause, false, true);
        setStackTrace(original.getStackTrace());
    }


    static AcpRedactedFailure of(Throwable failure) {
        Throwable[] chain = new Throwable[MAX_DEPTH];
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        int depth = 0;
        for (Throwable current = failure; current != null && depth < MAX_DEPTH && seen.add(current); current = current.getCause()) {
            chain[depth++] = current;
        }
        AcpRedactedFailure copy = null;
        for (int i = depth - 1; i >= 0; i--) {
            copy = new AcpRedactedFailure(chain[i], copy);
        }
        return copy;
    }


    private static String label(Throwable original) {
        String name = original.getClass().getName();
        return original instanceof AcpException acp && acp.getCode() != null ? name + " code=" + acp.getCode() : name;
    }
}
