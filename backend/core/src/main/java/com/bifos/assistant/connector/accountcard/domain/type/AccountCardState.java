package com.bifos.assistant.connector.accountcard.domain.type;

/** 저장한 계좌 카드의 상태다. 끝난 상태는 봉인한 본문에 이름으로 남으므로 이름을 바꾸지 않는다. */
public enum AccountCardState {
    /** 사람의 답을 기다린다. */
    OPEN,
    /** 답을 받아 처리하고 있다. */
    WORKING,
    /** 누른 대로 했다. */
    DONE,
    /** 넣은 번호가 이미 저장한 계좌라 더하지 않았다. */
    ALREADY_SAVED,
    /** 사람이 하지 않기로 했다. */
    CLOSED,
    /** 답 없이 시간이 지났다. */
    EXPIRED,
    /** 카드를 띄운 뒤 계좌가 바뀌었거나 없어져 하지 않았다. */
    CHANGED,
    /** 처리하다 끊겨 됐는지 모른다. */
    UNKNOWN
}
