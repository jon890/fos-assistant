package com.bifos.assistant.browser.domain;

/**
 * 브라우저를 가리키는 값이다. 사용자와 그 브라우저를 쓰는 일의 열쇠로 이뤄진다. 사용자 번호만으로는 만들 수 없어 어느 일이 쓰는지 모르는 코드가 브라우저를
 * 조작하지 못한다(docs/features/browser/browser-per-subtask/design.md 의 「자리와 배정」).
 *
 * @param userId 브라우저의 주인
 * @param work 일의 열쇠. {@code orchestration} 이 실행에서 만들고 이 패키지는 뜻을 모른다
 */
public record BrowserKey(Long userId, String work) {
    public BrowserKey {
        if (userId == null) {
            throw new IllegalArgumentException("browser key needs a user");
        }
        if (work == null || work.isBlank()) {
            throw new IllegalArgumentException("browser key needs a work");
        }
    }
}
