package com.bifos.assistant.memory.profilehold.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

/**
 * 비서가 가림이 있는 기억을 고치지 못한다. 고치기 전에 던지므로 기억과 가림은 그대로다. 도구 결과 글은 부른 도구가 까닭으로 고른다
 * ({@code docs/features/memory/user-profile/design.md} 의 「가린 글로 읽기(PR2)」).
 */
public class MemoryHeldEditRefused extends ApiException {

    private final Reason reason;
    private final int contentMax;


    private MemoryHeldEditRefused(Reason reason, int contentMax) {
        super(ErrorCode.MEMORY_REVISION_CONFLICT, "the held memory cannot be revised: " + reason.name());
        this.reason = reason;
        this.contentMax = contentMax;
    }


    /** 가림이 낡아 다시 나누는 중이다. */
    public static MemoryHeldEditRefused stale() {
        return new MemoryHeldEditRefused(Reason.STALE, 0);
    }


    /** 나누지 못한 기억이다. 사용자가 기억 화면에서 고쳐야 다시 나눈다. */
    public static MemoryHeldEditRefused unsplit() {
        return new MemoryHeldEditRefused(Reason.UNSPLIT, 0);
    }


    /**
     * 칸 구절을 다시 붙이면 본문 상한을 넘는다.
     *
     * @param contentMax 비서가 줄 수 있는 본문 길이. 도구의 상한에서 붙일 구절 길이를 뺀 값이다
     */
    public static MemoryHeldEditRefused tooLong(int contentMax) {
        return new MemoryHeldEditRefused(Reason.TOO_LONG, Math.max(contentMax, 0));
    }


    public Reason reason() {
        return reason;
    }


    /** {@link Reason#TOO_LONG} 일 때 비서가 줄 수 있는 본문 길이다. 다른 까닭이면 0 이다. */
    public int contentMax() {
        return contentMax;
    }


    /** 고치지 못한 까닭이다. */
    public enum Reason {
        STALE,
        UNSPLIT,
        TOO_LONG
    }
}
