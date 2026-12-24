package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.function.BooleanSupplier;

/**
 * 로그인이나 연결을 마친 뒤 사용자 메시지 없이 같은 답을 이어 가는 turn 하나를 여는 데 필요한 것이다.
 *
 * @param user 대화 주인
 * @param conversationId 이어 갈 대화
 * @param originExecutionId 그 넘기기를 낸 실행. 이어 간 답이 이 실행의 답에 붙는다
 * @param text Hermes 입력으로만 보내는 정해 둔 글. 사용자 메시지로 저장하지 않는다
 * @param initialPlan 로그인 확인을 처음 요청한 계획. 카드를 마친 뒤의 이어 가기나 일반 이어 가기이면 null
 * @param notStarted 넘기기를 닫았는데 이어 가는 실행이 생기기 전에 실패하면 부른다. 닫은 것을 되돌려 사용자가 카드에서 다시 하게 한다. 되돌리지 않으면 null
 * @param close 대화 잠금을 잡은 뒤 넘기기를 닫는다. 이미 닫혔으면 거짓이다
 */
public record LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier close, LoginStart initialPlan,
    Runnable notStarted) {

    public LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier close, LoginStart initialPlan) {
        this(user, conversationId, originExecutionId, text, close, initialPlan, null);
    }


    public LoginContinuationRequest(CurrentUser user, Long conversationId, Long originExecutionId, String text, BooleanSupplier close) {
        this(user, conversationId, originExecutionId, text, close, null, null);
    }
}
