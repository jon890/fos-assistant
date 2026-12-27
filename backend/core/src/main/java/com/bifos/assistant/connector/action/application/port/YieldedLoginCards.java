package com.bifos.assistant.connector.action.application.port;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 새 부탁의 답에 브라우저 자리를 내준 로그인 카드다(docs/features/browser/browser-lock/design.md 의 「새 부탁이 거두는 로그인 카드」).
 *
 * <p>카드는 열린 채이고, 자리를 내준 동안만 브라우저를 막지 않는다. 받은 답이 끝나거나 사용자가 그 카드를 쓰거나 {@link #LIMIT} 이 지나면 앞 카드가 자리를 되찾는다.
 */
public interface YieldedLoginCards {

    /** 자리를 내주는 가장 긴 시간이다. 그동안 만료 점검이 그 카드를 닫지 않는다. */
    Duration LIMIT = Duration.ofMinutes(10);


    /** 그 카드의 자리를 그 답에 내준다. */
    void yieldTo(ConnectorAction card, AgentExecution taker);


    /** 그 카드가 지금 자리를 내준 채인가. */
    boolean yielded(ConnectorAction card);


    /** {@link #yielded(ConnectorAction)} 와 같되, 내준 뒤 사용자가 원격 화면을 만졌으면 자리를 되찾게 한다. */
    boolean yielded(ConnectorAction card, Instant screenActiveAt);


    /** 그 답이 자리를 받은 카드들이다. */
    List<ConnectorAction> takenBy(Long userId, Long treeRootId);


    /** 그 사용자의 자리를 내준 카드 번호다. 그 카드의 탭은 받은 답이 읽는다. */
    List<Long> ids(Long userId);


    /** 사용자가 그 카드를 다시 쓴다. 앞 카드가 자리를 되찾는다. */
    void takeBack(UUID card);
}
