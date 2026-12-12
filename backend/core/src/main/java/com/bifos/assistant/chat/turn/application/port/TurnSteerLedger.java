package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.turn.application.dto.SteerSettlement;
import java.util.List;

/**
 * steer 말풍선 행과 대기 줄의 steer 칸을 저장하는 자리다(ADR-20261116 / run-steer). 언제 무엇을 부를지는 {@code TurnSteers} 가 정한다.
 *
 * <p>구현은 {@code chat.nextturn} 이 갖는다. 하위 기능 순서({@code turn} 이 {@code nextturn} 을 부르지 않는다)를 지키려고 포트로
 * 둔다.
 */
public interface TurnSteerLedger {

    /**
     * 끝난 turn 의 「전달됨」 말풍선을 끝난 방식대로 정리한다. 말풍선 상태 변경, 대기 줄 앞에 넣기, 멈춤은 한 트랜잭션이다. 실패하면 예외를 올린다.
     *
     * @param rootExecutionId 그 turn 의 루트 실행
     */
    void settle(Long rootExecutionId, Long conversationId, SteerSettlement settlement);


    /**
     * 런타임이 받았다. 대기 글을 빼고 「전달됨」 말풍선을 한 트랜잭션에 저장한다.
     *
     * @param executionId 끼워 넣은 turn 의 루트 실행
     * @param child 받은 순간 돈 자식의 종류. 없으면 null
     */
    void accept(Conversation conversation, Long pendingId, String text, Long userId, Long executionId, SteerChild child);


    /** 런타임이 받지 않았다. 「끼우는 중」 표시를 지우고 그 글이 답이 끝난 뒤 다음 차례로 가게 둔다. */
    void reject(Conversation conversation, Long pendingId);


    /** 런타임이 받았는지 모른다. 「전달됐는지 확인 못 함」 말풍선을 남기고 같은 글을 줄 앞에 되돌려 멈춘다. */
    void unknown(Conversation conversation, Long pendingId, String text, Long userId, Long executionId);


    /** 결과를 저장하지 못해 남은 「끼우는 중」 글을 받았는지 모르는 글로 정리한다. */
    void resolveStaleSteering(Long conversationId);


    /** 그 대화에 맡긴 실행이 돌고 있는가. 말풍선의 자식 안내에 쓴다. */
    boolean delegationRunning(Long conversationId);


    /** 말풍선이 있는 대기 글을 다음 turn 으로 보낼 때 그 말풍선을 「다음 차례로 넘어감」 으로 바꾼다. 부르는 쪽의 트랜잭션 안에서 바꾼다. */
    void carryForward(Long conversationId, List<Long> messageIds);


    /** {@link #carryForward} 로 바꾼 말풍선을 화면에 알린다. 트랜잭션이 끝난 뒤 부른다. */
    void announce(Conversation conversation, List<Long> messageIds);
}
