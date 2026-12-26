package com.bifos.assistant.task.application.dto;

/** 「지금 실행」 을 누른 결과다. */
public enum RunNowOutcome {
    /** 새 회차를 시작했다. */
    STARTED,
    /** 새 회차를 만들었고, 다른 대화가 끝나면 정해 둔 간격이 연다. */
    WAITING,
    /** 그 작업의 회차가 이미 기다리거나 돌고 있어 새로 만들지 않았다. */
    ALREADY_RUNNING,
    /** 돌리지 않았다. 까닭은 {@link RunNowResult#reason} 이다. */
    SKIPPED
}
