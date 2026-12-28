package com.bifos.assistant.browser.login.application.dto;

import java.util.Optional;

/**
 * 저장 판정의 결과다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장」). 카드 응답의 {@code notice} 로 옮긴다.
 */
public enum SaveOutcome {
    /** 새로 저장했다. */
    SAVED("saved"),
    /** 이미 있던 줄의 값을 바꿨다. */
    REPLACED("saved"),
    /** 설정 값이 꺼졌거나 데이터 key 를 쓸 수 없어 저장하지 않았다. */
    UNAVAILABLE("save_unavailable"),
    /** 로그인 호스트가 그 사이트의 것이 아니거나 공개 웹 주소가 아니라 저장하지 않았다. */
    BLOCKED(null),
    /** 그 사이트의 스위치가 꺼져 있어 저장하지 않았다. */
    DISABLED(null),
    /** 값을 받은 뒤 그 사이트의 저장값이 바뀌어 늦은 저장이 덮지 않았다. */
    CHANGED(null),
    /** 받은 값에 저장할 새 값이 없어 있던 그대로 두었다. */
    UNCHANGED(null),
    /** 다른 칸은 저장했지만, 받은 통신사는 이번에만 쓰는 것이라 저장된 다른 통신사를 남겼다. */
    REPLACED_KEEPING_CARRIER("saved"),
    /** 저장할 새 값이 없고, 받은 통신사는 이번에만 쓰는 것이라 저장된 다른 통신사를 남겼다. */
    UNCHANGED_KEEPING_CARRIER(null),
    /** 아이디를 몰라 저장하지 않았다. */
    SKIPPED("save_skipped");


    private final String notice;


    SaveOutcome(String notice) {
        this.notice = notice;
    }


    /** 값을 저장소에 적었는가. */
    public boolean stored() {
        return this == SAVED || this == REPLACED || this == REPLACED_KEEPING_CARRIER;
    }


    /** 카드에서 받은 것과 다른 통신사가 저장값에 남았는가. */
    public boolean keptCarrier() {
        return this == REPLACED_KEEPING_CARRIER || this == UNCHANGED_KEEPING_CARRIER;
    }


    /** 카드에 알릴 코드다. 알리지 않는 결과는 빈 값이다. */
    public Optional<String> notice() {
        return Optional.ofNullable(notice);
    }
}
