package com.bifos.assistant.connector.assistantlogin.application.service;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 실행이 속한 일의 번호를 정한다(docs/features/browser/assistant-login/design.md 의 "일의 번호"). 한 일은 카드를 거쳐 이어 가는 실행까지다. 저장한 비밀번호를
 * 넣은 횟수를 이 번호로 세어, 카드를 거칠 때마다 0 부터 다시 세지 않게 한다.
 *
 * <p>하위 작업은 하위 작업의 번호이고, 그 밖에는 처음 루트 실행의 번호다. 앞 실행은 이어 가는 실행의 사건 줄({@link ExecutionQuestions#continuedFrom})이 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginWorks {

    /** 앞 실행을 모르는 채 기억할 루트 수의 상한이다. */
    private static final int MAX_UNKNOWN = 512;

    private final ExecutionQuestions questions;
    private final AgentExecutionRepository executions;
    /** 이어 가는 실행인데 앞 실행을 적지 못한 루트다. 횟수를 셀 수 없어 저장한 비밀번호를 넣지 않는다. */
    private final Set<Long> unknown = Collections.synchronizedSet(Collections.newSetFromMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
            return size() > MAX_UNKNOWN;
        }
    }));


    /**
     * 이어 가는 실행을 Hermes 로 보내기 전에, 앞 실행이 적혀 있는지 본다. 적혀 있지 않으면 한 번 더 적어 서버가 다시 떠도 같은 일로 센다. 던지지 않는다.
     *
     * @param originId 카드를 띄운 앞 실행
     */
    public void continued(Long rootId, Long originId) {
        try {
            if (questions.continuedFrom(rootId).isPresent()) {
                return;
            }
            questions.continueFrom(rootId, originId);
            if (questions.continuedFrom(rootId).isPresent()) {
                return;
            }
        } catch (RuntimeException ex) {
            log.warn("이어 가는 실행의 앞 실행을 적지 못했다 executionId={} kind={}", rootId, ex.getClass().getSimpleName());
        }
        unknown.add(rootId);
    }


    /** 그 실행이 속한 일의 번호다. 앞 실행을 알 수 없으면 비어 있다. */
    public Optional<String> of(AgentExecution execution) {
        AgentExecution current = execution;
        while (current.subtaskId() == null) {
            Long root = current.treeRootId();
            if (unknown.contains(root)) {
                return Optional.empty();
            }
            Optional<Long> before = questions.continuedFrom(root);
            if (before.isEmpty()) {
                return Optional.of(BrowserTurnKeys.root(root));
            }
            // 앞 실행은 늘 먼저 만들어졌다. 번호가 줄지 않으면 잘못 이어진 줄이라 따라가지 않는다
            Optional<AgentExecution> origin = executions.findById(before.get())
                .filter(found -> found.userId().equals(execution.userId()) && found.treeRootId() < root);
            if (origin.isEmpty()) {
                return Optional.empty();
            }
            current = origin.get();
        }
        return Optional.of(BrowserTurnKeys.of(current));
    }
}
