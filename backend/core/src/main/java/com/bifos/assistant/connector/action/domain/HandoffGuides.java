package com.bifos.assistant.connector.action.domain;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비서가 넘길 때 쓴 한 줄을 화면에 보일 길이로 다듬는다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 2, 스펙
 * DECISION18). 내용으로 막지 않는다. 가짜 안내는 화면의 「비서의 안내」 표시와 사이트 주소로 사람이 알아본다(스펙 DECISION19).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HandoffGuides {

    /** 화면에 보일 최대 글자 수(코드 포인트)다. */
    public static final int MAX = 40;
    private static final String ELLIPSIS = "…";


    /**
     * 줄바꿈, 제어 문자(Cc), 서식 문자(Cf, 방향 바꿈과 영폭 문자 포함)를 빈칸 하나로 바꾸고 앞뒤 빈칸을 지운다. {@link #MAX} 자를 넘으면 그 하나 앞까지
     * 남기고 「…」 를 붙인다. 비거나 null 이면 빈 값이다.
     */
    public static Optional<String> clean(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        StringBuilder out = new StringBuilder();
        raw.codePoints().forEach(point -> {
            int type = Character.getType(point);
            boolean hidden = type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR;
            out.appendCodePoint(hidden ? ' ' : point);
        });
        String text = out.toString().strip();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (text.codePointCount(0, text.length()) <= MAX) {
            return Optional.of(text);
        }
        return Optional.of(text.substring(0, text.offsetByCodePoints(0, MAX - 1)).stripTrailing() + ELLIPSIS);
    }
}
