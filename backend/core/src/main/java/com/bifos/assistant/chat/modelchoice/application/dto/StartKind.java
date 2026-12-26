package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 실행이 무엇으로 시작했는가. 하루 한도를 볼지와 다 썼을 때 할 일을 정한다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
 *
 * <p>{@code ModelExecutionStart} 가 이 값을 꼭 받는다. 로그인 판단과 답 중 글 판단은 그 자리를 거치지 않고, 늘 도는 실행의 일부라 한도를 보지 않는다.
 */
public enum StartKind {

    /** 사람이 지금 청한 일이다. 보내기, 다시 시도, 대기 줄의 글, 단추로 연 살펴보기가 든다. */
    NEW_REQUEST(WhenExhausted.SWITCH),
    /** 사람 없이 새로 시작한 일이다. 예약 작업, 아침 브리핑, 살펴보기, 하루 정리, 처음 채우기가 든다. */
    UNATTENDED(WhenExhausted.SWITCH_WITH_LIVE_TOKEN),
    /** 추천 질문 만들기다. 없어도 되는 일이라 자기 구독을 쓰지 않는다. */
    STARTER_SUGGESTION(WhenExhausted.STOP),
    /** 이미 시작한 일을 잇는다. 원래 실행의 계정으로 돈다. */
    CONTINUATION(WhenExhausted.IGNORE),
    /** 도는 실행의 일부다. 공용 부모가 맡긴 일, 로그인 판단, 답 중 글 판단, 대화방 요약이 든다. */
    PART_OF_RUN(WhenExhausted.IGNORE),
    /** 자기 구독으로 도는 부모가 맡긴 일이다. 맡은 에이전트가 그 구독을 쓸 수 없어 공용으로 갈 차례면 멈춘다. */
    DELEGATED_FROM_PERSONAL(WhenExhausted.STOP),
    /** 품질 평가다. 어느 계정으로 돌든 한도에서 뺀다. */
    EVALUATION(WhenExhausted.IGNORE);


    /** 공용 계정으로 돌 차례에 오늘 한도를 다 썼으면 할 일이다. */
    public enum WhenExhausted {
        /** 한도를 보지 않고 공용으로 돈다. */
        IGNORE,
        /** 자기 구독으로 넘기고, 없으면 멈춘다. 거절된 토큰도 보내 본다. */
        SWITCH,
        /** 자기 구독으로 넘기되, 거절되거나 만료된 토큰은 없는 것으로 본다. */
        SWITCH_WITH_LIVE_TOKEN,
        /** 자기 구독을 찾지 않고 멈춘다. */
        STOP
    }


    private final WhenExhausted whenExhausted;


    StartKind(WhenExhausted whenExhausted) {
        this.whenExhausted = whenExhausted;
    }


    public WhenExhausted whenExhausted() {
        return whenExhausted;
    }
}
