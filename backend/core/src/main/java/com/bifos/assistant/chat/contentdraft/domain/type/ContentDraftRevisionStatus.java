package com.bifos.assistant.chat.contentdraft.domain.type;

/** 저장 본문을 내줄 수 있는지와 지운 이유다. */
public enum ContentDraftRevisionStatus {
    VALID,
    /** 가리킨 첨부나 관찰이 사라졌거나 맞지 않아 본문을 지웠다. 대화를 지웠거나 원고 주인이 대화 주인과 달라졌을 때도 이 값이다. */
    STALE,
    /** 원고의 보관 기한이 지나 본문을 지웠다. {@code STALE} 이던 줄도 이 값이 된다. */
    EXPIRED
}
