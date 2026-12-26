package com.bifos.assistant.connector.handoff.application.dto;

/** 시간이 지나 닫힌 로그인 카드를 기다리던 일의 지금 상태다. 아침 브리핑이 멈춘 일인지 가린다(docs/features/proactive/resume-yesterday/design.md 의 「만료된 로그인」). */
public enum ExpiredLoginState {
    /** 비서가 띄운 카드이고 아무도 다시 열지 않았다. 대화에서 이어졌는지는 부르는 쪽이 본다. */
    ANSWER,
    /** 하위 작업이 띄운 카드이고 그 하위 작업이 로그인 만료로 끝난 채다. */
    SUBTASK,
    /** 다시 열었거나 여는 중이거나, 그 하위 작업이 다른 길로 다시 진행됐다. */
    CONTINUED,
    /** 사이트가 로그인을 막았거나 막았는지 남긴 기록이 없다. */
    BLOCKED,
    /** 그 일을 그만뒀다. */
    STOPPED,
    /** 브리핑이나 예약 작업에서 올라온 일이다. */
    UNATTENDED
}
