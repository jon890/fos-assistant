package com.bifos.assistant.proactive.check.domain;

/**
 * 조건 지켜보기의 확인 한 번이 남긴 결과다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). 바깥 화면에서 온 글이라 모델에 다시 넣을 때는
 * {@code <external-data>} 로 감싼다.
 *
 * @param state 지금 본 상태. 다음 확인이 견줄 글이다
 * @param news 사용자에게 지금 알릴 새 소식인가
 * @param notice 알림 한 줄. 알리지 않으면 null 일 수 있다
 * @param source 본 화면의 http(s) 절대 주소. 없거나 다른 꼴이면 null
 * @param halt 사이트가 더 보지 못하게 막은 까닭. 막지 않았으면 null
 */
public record WatchResult(String state, boolean news, String notice, String source, String halt) {

    /** 사이트가 막아 더 보지 않아야 하는가. */
    public boolean halted() {
        return halt != null;
    }
}
