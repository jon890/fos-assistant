package com.bifos.assistant.followup.application.port;

import com.bifos.assistant.followup.application.dto.StartedWork;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 할 일에서 시작한 일이 답을 마친 뒤에도 남았는지 읽는 포트다. 구현은 {@code connector.payment} 다. {@code followup} 은 사람 차례의 카드와 맡긴 하위 일을
 * 모른다(docs/features/connectors/card-statement/design.md 의 「두 번 누르기 막기」).
 */
public interface StartedWorkStates {

    /**
     * 그 시작에서 나온 사람 차례의 카드가 열려 있거나 이어 간 실행이나 맡긴 하위 일이 남은 것만 고른다. 카드가 만료되거나 닫혔고 남은 실행이 없으면 고르지 않는다. 할 일 목록이 한꺼번에
     * 물으므로 일마다 조회를 되풀이하지 않는다.
     *
     * @param works 한 대화에서 시작한 일들
     * @return 남은 일의 {@link StartedWork#questionMessageId}
     */
    Set<Long> unfinished(CurrentUser user, Long conversationId, Collection<StartedWork> works);


    /** 시작 하나를 볼 때 쓴다. */
    default boolean unfinished(CurrentUser user, Long conversationId, Long questionMessageId, Collection<Long> rootExecutionIds) {
        return !unfinished(user, conversationId, List.of(new StartedWork(questionMessageId, Set.copyOf(rootExecutionIds)))).isEmpty();
    }
}
