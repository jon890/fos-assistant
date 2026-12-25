package com.bifos.assistant.followup.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;

/**
 * 「지금 하기」 로 시작한 일이 답을 마친 뒤에도 남았는지 읽는 포트다. 구현은 {@code connector.payment} 다. {@code followup} 은 사람 차례의 카드와 맡긴 하위 일을
 * 모른다(docs/features/connectors/card-statement/design.md 의 「두 번 누르기 막기」).
 */
public interface StartedWorkStates {

    /**
     * 그 시작에서 나온 사람 차례의 카드가 열려 있거나 이어 간 실행이나 맡긴 하위 일이 남았는가. 카드가 만료되거나 닫혔고 남은 실행이 없으면 거짓이다.
     *
     * @param questionMessageId 시작 글의 사용자 메시지
     * @param rootExecutionIds 그 메시지로 시작한 루트 실행
     */
    boolean unfinished(CurrentUser user, Long conversationId, Long questionMessageId, Collection<Long> rootExecutionIds);
}
