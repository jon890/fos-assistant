package com.bifos.assistant.quality.pastask.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.quality.domain.ScenarioDefinition.PastAsk;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 평가 전용 사용자의 대화에 지난 부탁을 합성 글로 넣는다(docs/features/admin/scenario-checks/flow.md 의 "비서 제안 발화").
 *
 * <p>비서 제안은 지난 날의 부탁을 보고 고르는데, 평가는 하루 안에 끝나 며칠에 걸친 부탁을 실제로 보낼 수 없다. 그래서 사람이 보낸 메시지와 그 답 실행을 지난 시각으로 넣는다. 모델은
 * 부르지 않는다. 대화는 부르는 쪽이 만들고 지운다. 실행 줄은 지우지 않으므로(rule-47) 토큰이 빈 채 남는다.
 */
@Component
@RequiredArgsConstructor
public class PastAsks {

    /** 합성 답이 걸린 것으로 적는 시간이다. 부탁이 끝난 일로 보이게만 한다. */
    private static final Duration ANSWERED_IN = Duration.ofSeconds(20);

    private final AppUserRepository users;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * 부탁마다 사용자 메시지 하나와 성공한 답 실행 하나를 넣고 잇는다.
     *
     * @throws IllegalArgumentException 평가 전용 사용자가 아니다
     */
    @Transactional
    public void seed(CurrentUser evaluation, Agent agent, Long conversationId, List<PastAsk> asks) {
        if (users.findById(evaluation.id()).filter(AppUser::evaluation).isEmpty()) {
            throw new IllegalArgumentException("only the evaluation user can have synthetic asks");
        }
        ZonedDateTime today = clock.instant().atZone(serviceTime.zone());
        for (PastAsk ask : asks) {
            Instant at = today.toLocalDate().minusDays(ask.daysAgo()).atTime(LocalTime.parse(ask.at())).atZone(serviceTime.zone()).toInstant();
            ChatMessage message = messages.save(ChatMessage.fromUser(conversationId, evaluation.id(), ask.text(), at));
            AgentExecution execution = executions.saveAndFlush(AgentExecution.builder()
                .userId(evaluation.id())
                .conversationId(conversationId)
                .agentId(agent.id())
                .profileName(agent.runtimeTarget().unit())
                .runtime(agent.runtimeTarget().kind())
                .costMode(agent.costMode())
                .status(ExecutionStatus.SUCCEEDED)
                .fromUnattendedWork(false)
                .quotaScope(QuotaScope.EVALUATION)
                .timing(at, at.plus(ANSWERED_IN))
                .build());
            questions.link(execution.id(), message.id());
        }
    }
}
