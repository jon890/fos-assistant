package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.testsupport.TestExecutions;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카드가 그 카드를 만든 일의 브라우저를 가리키는지 본다(docs/features/browser/browser-per-subtask/design.md 의 「호출과 소유권」). */
class CardBrowserKeysTest {

    private static final UUID CARD = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final CardBrowserKeys keys = new CardBrowserKeys(executions);


    @Test
    @DisplayName("하위 작업의 실행이 만든 카드는 그 하위 작업의 브라우저를, 대화의 실행이 만든 카드는 그 실행 트리의 브라우저를 가리킨다")
    void followsTheWorkThatMadeTheCard() {
        execution(31L, 7L, 30L, 5L);
        execution(41L, 7L, 40L, null);

        assertThat(keys.of(7L, 31L, CARD)).isEqualTo(new BrowserKey(7L, "subtask:5"));
        assertThat(keys.of(7L, 41L, CARD)).isEqualTo(new BrowserKey(7L, "turn:40"));
    }


    @Test
    @DisplayName("만든 실행을 모르거나 남의 실행이면 다른 일의 브라우저가 아니라 그 카드만의 열쇠를 쓴다")
    void unknownOriginUsesItsOwnKey() {
        execution(31L, 8L, 30L, 5L);
        when(executions.findById(99L)).thenReturn(Optional.empty());

        BrowserKey own = new BrowserKey(7L, "action:" + CARD);
        assertThat(keys.of(7L, 31L, CARD)).isEqualTo(own);
        assertThat(keys.of(7L, 99L, CARD)).isEqualTo(own);
        assertThat(keys.of(7L, null, CARD)).isEqualTo(own);
        assertThat(keys.ofExecution(7L, 31L)).isEmpty();
    }


    private void execution(Long id, Long userId, Long rootId, Long subtaskId) {
        AgentExecution execution = TestExecutions.execution();
        when(execution.userId()).thenReturn(userId);
        when(execution.treeRootId()).thenReturn(rootId);
        when(execution.subtaskId()).thenReturn(subtaskId);
        when(executions.findById(id)).thenReturn(Optional.of(execution));
    }
}
