package com.bifos.assistant.chat.conversation.domain.type;

import java.util.Set;

/** 대화가 무엇을 하려고 열렸는지다. 만들 때 정하고 바뀌지 않는다. */
public enum ConversationPurpose {
    /** 사용자가 묻고 에이전트가 답하는 보통 대화. */
    CHAT,
    /**
     * 먼저 살펴보기의 결과가 남던 옛 점검 대화(ADR-080). 지금은 새로 만들지 않고, 남은 것은 지난 대화 정리 PR2 의 마이그레이션이 지운다.
     */
    CHECK,
    /**
     * 기본 비서와 늘 이어지는 대화방(docs/features/agent/agent-team/spec.md 의 REQ8). 사용자마다 하나를 이어 쓰고, 목록에서 빠져 사이드바
     * 맨 위에 따로 보인다.
     */
    ROOM,
    /**
     * 살펴보기 한 번이 도는 점검 자리(ADR-20261203 / check-run-spot). 살펴보기마다 새로 만들고, 도는 실행과 열린 승인, 넘기기가 없어지면
     * 정리기가 지운 것으로 적는다. 사용자에게 보이지 않는다.
     */
    CHECK_RUN;


    /** 점검 종류 묶음. 질의에 넘긴다. */
    public static final Set<ConversationPurpose> CHECKS = Set.of(CHECK, CHECK_RUN);


    /** 살펴보기의 읽기 경계가 적용되는 점검 종류인가. 옛 점검 대화와 점검 자리를 같게 본다. */
    public boolean isCheck() {
        return this == CHECK || this == CHECK_RUN;
    }
}
