package com.bifos.assistant.usage.quota.domain.type;

/** 오늘 한도를 얼마나 썼는가. 관리자 화면과 입력창 안내, 한도 판정이 같은 값을 읽는다. */
public enum DailyQuotaStatus {
    /** 80% 보다 적게 썼다. */
    AVAILABLE,
    /** 80% 이상 썼고 한도에는 이르지 않았다. */
    LOW,
    /** 쓴 금액이 한도 이상이다. */
    EXHAUSTED
}
