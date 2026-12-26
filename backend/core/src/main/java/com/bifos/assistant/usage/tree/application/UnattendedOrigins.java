package com.bifos.assistant.usage.tree.application;

import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새 실행이 물려받을 "사람이 시작하지 않은 일에서 나왔는가" 를 앞 실행에서 읽는다. 물려받는 규칙은
 * {@code docs/features/proactive/next-step-habit/design.md} 의 「사람이 시작한 일인지 판정하기」 가 갖는다.
 *
 * <p>앞 실행을 알 수 없으면 언제나 참이다. 습관 문서와 묶음을 다루는 범위, 예약 제안이 세는 부탁, 결과 답에서 묶음 쓰기를 여는 예외에만
 * 쓰고, 무인 실행을 막는 다른 도구 판정은 {@link AgentExecution#unattended} 를 그대로 본다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UnattendedOrigins {

    private final AgentExecutionRepository executions;


    /** 그 실행이 사람이 시작하지 않은 일에서 나왔는가. 번호가 없거나 줄이 없으면 참이다. */
    public boolean fromUnattendedWork(Long executionId) {
        return executionId == null || executions.findById(executionId).map(this::judge).orElse(true);
    }


    /**
     * 그 실행이 바깥 서비스를 보기만 하는 실행인가. 로그인 뒤 이어 가는 답, 하위 실행, 결과를 전하는 답이 앞 실행의 이 값을 물려받는다. 값을 적기 전의 실행은 트리 루트의
     * 무인 표시로 정한다. 실행을 찾지 못하면 사람과의 대화로 본다. 참으로 보면 사용자가 대화에서 시킨 쓰기까지 하지 않게 된다.
     */
    public boolean viewOnly(Long executionId) {
        return executionId != null && executions.findById(executionId).map(this::judgeViewOnly).orElse(false);
    }


    /**
     * 그 실행이 그 사용자의 것이고 바깥 서비스에 쓸 수 있는가. 단추로 이어 가는 글은 이것이 참일 때만 쓰기를 연다. {@link #viewOnly} 와 달리 번호가 없거나 줄을 찾지
     * 못하거나 남의 실행이면 거짓이다. 사용자가 직접 쓴 말이 아니라서, 어느 일을 이어 가는지 모르면 보기만 한다.
     */
    public boolean writable(Long userId, Long executionId) {
        return executionId != null && executions.findById(executionId).filter(execution -> Objects.equals(execution.userId(), userId))
            .map(execution -> !judgeViewOnly(execution)).orElse(false);
    }


    /** {@link #writable(Long, Long)} 이면서 그 대화의 실행인가. 화면이 보낸 번호를 볼 때 쓴다. */
    public boolean writable(Long userId, Long conversationId, Long executionId) {
        return executionId != null && executions.findById(executionId).filter(execution -> Objects.equals(execution.conversationId(), conversationId)).isPresent()
            && writable(userId, executionId);
    }


    /**
     * 그 실행에서 이어 가는 답이 물려받을 예약 작업 발화의 번호다. 결과를 맡긴 하위 실행에서 냈어도 처음 연 답의 값을 받게 실행 트리의 루트에서 읽는다. 발화의 답이
     * 아니거나 실행을 찾지 못하면 null 이다. 맡긴 하위 실행을 열 때는 쓰지 않는다. 사람이 켠 쓰기 허용은 하위 실행에 통하지 않는다.
     */
    public Long scheduledRunId(Long executionId) {
        return executionId == null ? null : executions.findById(executionId).map(this::rootScheduledRunId).orElse(null);
    }


    /** 결과마다 읽은 예약 작업 발화의 번호다. 발화의 것이 아닌 결과는 null 로 넣어, 부르는 쪽이 모두 같은지 보게 한다. */
    public List<Long> scheduledRunIds(Collection<AgentExecution> found) {
        return found.stream().map(this::rootScheduledRunId).toList();
    }


    /** 그 실행이 품질 평가인가. 번호가 없거나 줄이 없거나 한도 구분을 적기 전의 줄이면 거짓이다. 모르는 실행을 하루 한도에서 빼지 않는다. */
    public boolean evaluation(Long executionId) {
        return executionId != null && executions.findById(executionId).map(UnattendedOrigins::judgeEvaluation).orElse(false);
    }


    /** 모두 품질 평가의 실행인가. 비어 있으면 참이다. */
    public boolean allEvaluation(Collection<AgentExecution> found) {
        return found.stream().allMatch(UnattendedOrigins::judgeEvaluation);
    }


    /** 그 실행이 하위 실행에 물려줄 출처다. */
    public RunOrigin of(Long executionId) {
        return new RunOrigin(fromUnattendedWork(executionId), viewOnly(executionId), evaluation(executionId));
    }


    /** 하나라도 바깥 서비스를 보기만 하는 실행인가. 비어 있으면 거짓이다. */
    public boolean anyViewOnly(Collection<AgentExecution> found) {
        return found.stream().anyMatch(this::judgeViewOnly);
    }


    /** 하나라도 사람이 시작하지 않은 일에서 나왔는가. 비어 있으면 거짓이다. */
    public boolean anyFromUnattendedWork(Collection<AgentExecution> found) {
        return found.stream().anyMatch(this::judge);
    }


    /**
     * 그 질문에 처음 답한 실행의 값이다. 예약 작업의 지시도 사용자 메시지로 저장돼 다시 시도할 수 있다. 예약 turn 은 질문에 연결하지 않으므로, 연결된 실행이 없으면
     * 참이다. 메시지에는 사람이 쓴 질문인지 예약 지시인지 구분하는 값이 없다. 그래서 사람의 질문을 저장한 뒤 실행 줄이 생기기 전에 서버가 끊기면, 그 질문을 다시 시도한
     * 답은 습관 문서를 받지 않는다. 질문 번호에는 색인이 없어 사용자와 대화 번호로 함께 좁힌다.
     */
    public boolean questionFromUnattendedWork(Long userId, Long conversationId, Long questionMessageId) {
        return questionMessageId == null
            || executions.findFirstByUserIdAndConversationIdAndQuestionMessageIdOrderByIdAsc(userId, conversationId, questionMessageId)
                .map(this::judge).orElse(true);
    }


    private boolean judgeViewOnly(AgentExecution execution) {
        return execution.viewOnly() != null ? execution.viewOnly()
            : executions.countUnattendedIn(List.of(execution.treeRootId())) > 0;
    }


    private Long rootScheduledRunId(AgentExecution execution) {
        Long rootId = execution.treeRootId();
        return Objects.equals(rootId, execution.id()) ? execution.scheduledRunId()
            : executions.findById(rootId).map(AgentExecution::scheduledRunId).orElse(null);
    }


    private static boolean judgeEvaluation(AgentExecution execution) {
        return execution.quotaScope() == QuotaScope.EVALUATION;
    }


    private boolean judge(AgentExecution execution) {
        return execution.startedFromUnattendedWork(executions::findById);
    }
}
