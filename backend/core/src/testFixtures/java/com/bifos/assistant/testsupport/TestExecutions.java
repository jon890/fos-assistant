package com.bifos.assistant.testsupport;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 실행 줄의 대역이다. 이 실행이 쓰는 브라우저의 일 키({@link AgentExecution#browserWork})는 본 코드처럼 하위 작업 번호나 트리 루트 번호로 만든다. 둘 다 정하지 않은
 * 대역의 키는 {@link com.bifos.assistant.browser.domain.BrowserKeys#browser(Long)} 와 같은 {@code turn:1} 이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestExecutions {

    public static AgentExecution execution() {
        return mock(AgentExecution.class, call -> "browserWork".equals(call.getMethod().getName()) ? work((AgentExecution)call.getMock())
            : RETURNS_DEFAULTS.answer(call));
    }


    private static String work(AgentExecution execution) {
        // 정하지 않은 번호를 Mockito 는 0 으로 답한다
        if (set(execution.subtaskId())) {
            return AgentExecution.SUBTASK_WORK + execution.subtaskId();
        }
        return AgentExecution.TURN_WORK + (set(execution.treeRootId()) ? execution.treeRootId() : 1L);
    }


    private static boolean set(Long id) {
        return id != null && id != 0L;
    }
}
