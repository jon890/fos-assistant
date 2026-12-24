package com.bifos.assistant.chat.search.application.dto;

/**
 * 이어 볼 자리다. 두 가지다.
 *
 * <ul>
 * <li>새 구간: {@code first} 가 null 이다. {@code last} 보다 앞의 줄부터 본다.
 * <li>고정한 구간: {@code first} 부터 {@code last} 까지(최근 것부터)를 다시 풀어 {@code given} 건 다음부터 준다.
 * </ul>
 */
public record PastSearchPlace(Long first, long last, int given) {


    /** 처음 찾을 때다. 가장 최근 줄부터 본다. */
    public static final PastSearchPlace START = before(Long.MAX_VALUE);

    public static PastSearchPlace before(long messageId) {
        return new PastSearchPlace(null, messageId, 0);
    }


    /** 앞 호출이 본 구간을 다시 보는가. */
    public boolean pinned() {
        return first != null;
    }
}
