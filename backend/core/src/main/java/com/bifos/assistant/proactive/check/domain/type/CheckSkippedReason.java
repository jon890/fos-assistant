package com.bifos.assistant.proactive.check.domain.type;

/** 모델을 부르지 않고 먼저 살펴보기를 끝낸 까닭이다. */
public enum CheckSkippedReason {
    NO_CHANGE,
    UNREAD_REPORT,
    QUIET_HOURS,
    /** 매일 깨우기와 사건 감지가 오늘 알릴 수 있는 횟수를 다 썼다. */
    NOTICE_LIMIT,
    /** 사용자가 오늘 공용 사용량을 다 썼고 이어 갈 자기 구독이 없다. */
    SHARED_QUOTA_EXHAUSTED
}
