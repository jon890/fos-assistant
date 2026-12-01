package com.bifos.assistant.task.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.port.AgentConnectorNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 아침 브리핑 발화 하나를 기본 대화의 살펴보기로 연다(ADR-20261130 / morning-briefing). 규칙은 {@code docs/features/proactive/proactive/README.md} 의
 * 「아침 브리핑」 의 「발화」 가 갖는다.
 *
 * <p>{@code connector} 가 {@code proactive} 보다 위층이라 연결과 판정 plugin 은 여기서 보고 맡길 곳의 code 만 넘긴다. 기본 비서는 발화 때
 * 다시 찾는다. Hermes 를 부르기 전에 막는 까닭은 셋이다.
 *
 * <ul>
 * <li>기본 비서가 없다: {@code AGENT_UNAVAILABLE}
 * <li>기본 비서의 profile 에 판정 plugin 이 없거나 읽지 못했다, 또는 살펴보기를 설정으로 껐다: {@code BLOCKED}. 위험한 도구를 막을 수 없다
 * <li>판정 plugin 을 확인했고 준비된 연결이 붙은 자기 전문 에이전트가 없다: {@code NO_CONNECTIONS}. 대화와 푸시를 남기지 않는다
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BriefingTargets {

    private final PrimaryAgents primaryAgents;
    private final AgentService agents;
    private final AgentConnectorNames connectorNames;
    private final HermesConnectorClient installs;
    private final ProactiveCheckService proactiveChecks;


    /**
     * 판정을 지나면 살펴보기를 연다. 막히면 {@code skip} 을 부른다. 바쁘면 아무것도 하지 않아 발화가 {@code QUEUED} 로 남는다.
     *
     * @param link 저장한 살펴보기 줄의 번호와 대화로 발화 줄을 잇는다. 잇지 못하면 거짓
     * @return 살펴보기를 열었으면 참
     */
    boolean start(CurrentUser owner, BiPredicate<Long, Long> link, Consumer<TaskRunReason> skip) {
        Optional<Agent> primary = primaryAgents.of(owner);
        if (primary.isEmpty()) {
            skip.accept(TaskRunReason.AGENT_UNAVAILABLE);
            return false;
        }
        if (!guarded(primary.get())) {
            skip.accept(TaskRunReason.BLOCKED);
            return false;
        }
        List<String> delegates = delegates(owner, primary.get());
        if (delegates.isEmpty()) {
            skip.accept(TaskRunReason.NO_CONNECTIONS);
            return false;
        }
        try {
            proactiveChecks.startBriefing(owner, primary.get().code(), delegates, check -> {
                if (!link.test(check.id(), check.conversationId())) {
                    throw new IllegalStateException("morning briefing could not link its task run");
                }
            });
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY || ex.code() == ErrorCode.CONVERSATION_BUSY) {
                return false;
            }
            // 살펴보기를 꺼 둔 설정은 에이전트 탓이 아니다. 나머지 거절(에이전트 꺼짐, 지움)은 에이전트를 쓸 수 없는 것이다.
            skip.accept(ex.code() == ErrorCode.PROACTIVE_CHECK_UNAVAILABLE ? TaskRunReason.BLOCKED : TaskRunReason.AGENT_UNAVAILABLE);
            return false;
        }
        return true;
    }


    /** 요청자가 주인이고 켜진 전문 에이전트 가운데 준비된 연결이 붙었고 판정 plugin 이 있는 것의 code 다. code 순이다. */
    private List<String> delegates(CurrentUser owner, Agent primary) {
        List<Agent> own = agents.readableBy(owner).stream()
            .filter(agent -> !Objects.equals(agent.id(), primary.id()))
            .filter(agent -> Objects.equals(agent.ownerUserId(), owner.id()))
            .toList();
        if (own.isEmpty()) {
            return List.of();
        }
        Map<Long, List<String>> connected = connectorNames.readyConnectorNames(own.stream().map(Agent::id).toList());
        return own.stream()
            .filter(agent -> !connected.getOrDefault(agent.id(), List.of()).isEmpty())
            .filter(this::guarded)
            .map(Agent::code)
            .toList();
    }


    /** 그 에이전트의 profile 에 판정 plugin 이 있는가. 읽지 못하면 없는 것으로 본다. */
    private boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return false;
        }
    }
}
