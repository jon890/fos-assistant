package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브라우저 차례 줄의 열쇠 글을 만들고 읽는다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」). 하위 작업과 그 안에서 맡긴 실행은
 * {@code subtask:<하위 작업 번호>}, 그 밖의 실행은 트리 루트 실행 {@code turn:<실행 번호>} 다. 승인한 실행은 승인 줄 {@code action:<공개 번호>}, 상품 카드의
 * 결제 결정은 {@code offer:<공개 번호>} 다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」). {@code browser} 는 이 뜻을 모른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserTurnKeys {

    private static final String SUBTASK = AgentExecution.SUBTASK_WORK;
    private static final String TURN = AgentExecution.TURN_WORK;
    private static final String ACTION = "action:";
    private static final String OFFER = "offer:";


    /** 그 실행이 브라우저 차례 줄에 서는 열쇠다. 카드 뒤에 이어 가는 답은 카드를 띄운 일의 열쇠를 그대로 쓴다. */
    public static String of(AgentExecution execution) {
        return AgentExecution.browserWork(execution);
    }


    /** 그 실행의 일이 쓰는 브라우저다. */
    public static BrowserKey browser(AgentExecution execution) {
        return new BrowserKey(execution.userId(), of(execution));
    }


    /** 하위 작업이 아닌 실행 트리의 열쇠다. */
    public static String root(Long rootExecutionId) {
        return TURN + rootExecutionId;
    }


    public static String subtask(Long subtaskId) {
        return SUBTASK + subtaskId;
    }


    /** 승인한 실행이 승인 줄로 서는 열쇠다. */
    public static String action(UUID actionId) {
        return ACTION + actionId;
    }


    /** 상품 카드의 결제 결정이 서는 열쇠다. */
    public static String offer(UUID offerId) {
        return OFFER + offerId;
    }


    /** 승인한 실행의 열쇠인가. */
    public static boolean approval(String key) {
        return key != null && (key.startsWith(ACTION) || key.startsWith(OFFER));
    }


    /** 하위 작업의 열쇠면 그 번호다. */
    public static Optional<Long> subtaskId(String key) {
        return number(key, SUBTASK);
    }


    /** 그 밖의 실행의 열쇠면 트리 루트 실행 번호다. */
    public static Optional<Long> rootId(String key) {
        return number(key, TURN);
    }


    /** 승인 줄의 열쇠면 그 승인 줄의 공개 번호다. */
    public static Optional<UUID> actionId(String key) {
        return uuid(key, ACTION);
    }


    /** 상품 카드 결제의 열쇠면 그 상품 카드의 공개 번호다. */
    public static Optional<UUID> offerId(String key) {
        return uuid(key, OFFER);
    }


    private static Optional<UUID> uuid(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(key.substring(prefix.length())));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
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
