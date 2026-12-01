package com.bifos.assistant.connector.action.domain.type;

/**
 * 화면 넘기기를 닫은 까닭이다. 맡긴 일 카드가 끝 상태를 정할 때 읽는다(docs/features/chat/mobile-default-chat/design.md 의 「맡긴 일 카드의 상태
 * 모델」). DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다.
 */
public enum HandoffOutcome {
    /** 「다 했어요」 로 닫았고 이어 간다. */
    DONE,
    /** 「그만할래요」 나 「사지 않을래요」 로 닫았다. */
    STOPPED,
    /** 「다 했어요」 로 닫았지만 남긴 탭이나 연결이 없어 이어 가지 않았다. */
    UNAVAILABLE,
    /** 같은 플러그인이 새 넘기기를 냈다. 새 넘기기가 같은 카드에 보인다. */
    SUPERSEDED,
    /** 같은 플러그인의 다음 호출이 넘기기 없이 끝났다. */
    PLUGIN_SUCCEEDED
}
