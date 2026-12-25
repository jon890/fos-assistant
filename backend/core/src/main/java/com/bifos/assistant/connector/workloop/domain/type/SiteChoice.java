package com.bifos.assistant.connector.workloop.domain.type;

import java.util.Optional;

/** 사이트를 바꿀지 묻는 카드에서 사용자가 고른 답이다. 상수 이름을 선택 기록에 적으므로 바꾸지 않는다. */
public enum SiteChoice {
    /** 하던 일을 그대로 둔다. */
    KEEP,
    /** 하던 일을 멈추고 새 사이트로 옮긴다. */
    SWITCH;


    /** 요청의 글을 읽는다. 모르는 글이면 빈 값이다. */
    public static Optional<SiteChoice> of(String word) {
        for (SiteChoice choice : values()) {
            if (choice.name().equals(word)) {
                return Optional.of(choice);
            }
        }
        return Optional.empty();
    }
}
