package com.bifos.assistant.chat.nextturn.application.port;

import java.util.Set;

/**
 * 대화가 바빠 미뤄 둔 이어 가는 turn 이다. 비서 답의 로그인을 저장한 로그인으로 뒤에서 마쳤는데 카드를 띄운 turn 이 아직 돌던 경우다
 * (multi-task-card 설계 「비서의 먼저 로그인(PR4)」). 그만둔 주문서를 도는 답에 전하지 못해 미룬 마무리 답도 같다. 다음 turn 을 정하는 자리({@code NextTurnDispatcher})가 대기 메시지보다 먼저 연다.
 * 넘기기를 아는 {@code connector} 가 구현한다.
 */
public interface HeldContinuations {

    /** 미뤄 둔 이어 가기가 있는 대화다. 받지 않기가 풀린 뒤 다시 볼 대화를 고를 때 쓴다. */
    Set<Long> conversations();


    /**
     * 그 대화의 미뤄 둔 이어 가기를 연다.
     *
     * @return 이어 가는 turn 이 이 대화의 다음 turn 을 차지했다. 대화가 다시 바빠 그대로 미뤄 둔 때도 참이다. 미룬 것이 없거나 열지 못해 버렸으면 거짓
     */
    boolean start(Long conversationId);
}
