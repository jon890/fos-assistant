package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.repository.LoginJudgeExecutionRepository;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 답 중 글 판단 실행의 줄과 판단 기록을 남긴다(docs/features/chat/mid-turn-message/design.md 의 「판단 호출」, 「판단 기록」).
 *
 * <p>판단 줄은 대화 주인의 줄이고, 원래 에이전트를 기록하고 대화를 비우며 부모와 루트는 그 글을 보낼 때 돌던 turn 의 루트 실행이다. 그래서 실행 트리에서 그 turn 의 자식으로
 * 보이고 사용량은 그 사용자에게 센다. 사용자 실행 한도를 거치지 않는다(스펙 DECISION21). 줄과 판단 실행 표시({@code login_judge})를 한 트랜잭션으로
 * 커밋한 뒤 Hermes 에 보낸다. 판단 표시를 session 정리에 쓴다. 사용자 글, 지시문, 모델 답은 줄과 사건에 넣지 않는다.
 */
@Service
@RequiredArgsConstructor
public class MidTurnJudgeExecutions {

    /** 답 중 글 판단이 쓰는 Hermes session 번호의 앞머리다. Control Plane 만 정하므로 판단 줄을 이것으로 가린다. */
    public static final String SESSION_PREFIX = "mid-turn-judge-";

    private final AgentExecutionRepository executions;
    private final LoginJudgeExecutionRepository judges;
    private final ExecutionEventRepository events;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 판단 줄을 RUNNING 으로 만들고 판단 실행 표시와 함께 커밋한다.
     *
     * @param judge 원래 실행의 에이전트
     * @param rootExecutionId 그 글을 보낼 때 돌던 turn 의 루트 실행
     * @param quotaScope 이 판단이 쓰는 계정. 루트가 평가면 이 값 대신 평가로 적는다
     */
    public AgentExecution start(
        CurrentUser user, Agent judge, ModelChoice requested, ModelTier tier, String hermesSessionId, Long rootExecutionId,
        QuotaScope quotaScope) {
        return transactions.execute(status -> {
            Optional<AgentExecution> root = executions.findById(rootExecutionId);
            AgentExecution saved = executions.save(AgentExecution.builder()
                .userId(user.id())
                .agentId(judge.id())
                .conversationId(null)
                .profileName(judge.runtimeTarget().unit())
                .runtime(judge.runtimeTarget().kind())
                .costMode(judge.costMode())
                .startedAt(clock.instant())
                .hermesSessionId(hermesSessionId)
                .parentExecutionId(rootExecutionId)
                .rootExecutionId(rootExecutionId)
                .provider(requested == null ? null : requested.provider())
                .model(requested == null ? null : requested.model())
                .reasoningEffort(requested == null ? null : requested.reasoningEffort())
                .modelTier(tier == null ? null : tier.name())
                .contextChars(0L)
                .fromUnattendedWork(root.map(found -> found.startedFromUnattendedWork(executions::findById)).orElse(true))
                .quotaScope(QuotaScope.following(root.map(AgentExecution::quotaScope).orElse(null), quotaScope))
                .status(ExecutionStatus.RUNNING)
                .build());
            judges.markJudge(saved.id());
            return saved;
        });
    }


    /** 답 중 글 판단 실행의 줄인가. 로그인 판단과 맡긴 실행은 아니다. */
    public static boolean isJudge(AgentExecution execution) {
        return execution.hermesSessionId() != null && execution.hermesSessionId().startsWith(SESSION_PREFIX);
    }


    /** 판단 결과 사건({@code INTENT_JUDGED})을 판단 줄에 적는다. {@code detail} 에 사용자 글을 넣지 않는다. */
    public void recordVerdict(Long executionId, String detail) {
        transactions.executeWithoutResult(status -> events.save(ExecutionEvent.builder()
            .executionId(executionId)
            .sequence(0)
            .eventType(ExecutionEventType.INTENT_JUDGED)
            .detail(detail)
            .occurredAt(clock.instant())
            .build()));
    }
}
