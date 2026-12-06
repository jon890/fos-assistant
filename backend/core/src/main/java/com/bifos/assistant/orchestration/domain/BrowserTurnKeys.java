package com.bifos.assistant.orchestration.domain;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브라우저 차례 줄의 열쇠 글을 만들고 읽는다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). 하위 작업과 그 안에서 맡긴 실행은
 * {@code subtask:<하위 작업 번호>}, 그 밖의 실행은 트리 루트 실행 {@code turn:<실행 번호>} 다. {@code browser} 는 이 뜻을 모른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserTurnKeys {

    private static final String SUBTASK = "subtask:";
    private static final String TURN = "turn:";


    /** 그 실행이 브라우저 차례 줄에 서는 열쇠다. */
    public static String of(AgentExecution execution) {
        return execution.subtaskId() != null ? subtask(execution.subtaskId()) : TURN + execution.treeRootId();
    }


    public static String subtask(Long subtaskId) {
        return SUBTASK + subtaskId;
    }


    /** 하위 작업의 열쇠면 그 번호다. */
    public static Optional<Long> subtaskId(String key) {
        return number(key, SUBTASK);
    }


    /** 그 밖의 실행의 열쇠면 트리 루트 실행 번호다. */
    public static Optional<Long> rootId(String key) {
        return number(key, TURN);
    }


    private static Optional<Long> number(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(key.substring(prefix.length())));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }
}
