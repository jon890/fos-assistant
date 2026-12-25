package com.bifos.assistant.proactive.check.domain.type;

/** 발견을 「참고」 로 내린 까닭이다. 안전 경계와 사건 묶음의 경계만 있다. 조건은 {@code FindingJudgement} 가 갖는다. */
public enum FindingReason {
    /** 원문 주소가 {@code http} 나 {@code https} 의 절대 주소가 아니다. */
    NO_SOURCE,
    /** 사건 실행에서 주제 키가 입력의 새 항목 식별자가 아니다(ADR-20261105 / event-watch). */
    NOT_IN_EVENT
}
