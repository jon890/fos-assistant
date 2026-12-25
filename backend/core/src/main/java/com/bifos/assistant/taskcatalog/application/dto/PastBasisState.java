package com.bifos.assistant.taskcatalog.application.dto;

/** 지난 제안을 다음 제안의 입력에 넣을 때의 상태다. 상수 이름을 {@code SuggestContext.PastCard} 의 상태 글자로 넘긴다. */
public enum PastBasisState {
    HIDDEN,
    STARTED,
    /** 「이런 건 빼 줘」 로 뺐다. */
    EXCLUDED,
    /** 제어는 없고 화면에서 봤다. */
    SEEN,
    /** 제어도 없고 본 기록도 없다. */
    UNSEEN
}
