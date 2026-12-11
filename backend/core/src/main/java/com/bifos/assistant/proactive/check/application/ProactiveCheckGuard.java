package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.bifos.assistant.proactive.check.application.port.BriefingDelegateGuides;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 실행 하나가 먼저 살펴보기 트리 안에 있는지 정한다(ADR-080).
 *
 * <p>그 실행의 트리 루트({@link AgentExecution#treeRootId()})가 {@code proactive_check.root_execution_id} 에 있으면 살펴보기
 * 트리다. 커넥터 도구 판정, Control Plane MCP, 위임이 이 판정으로 읽기 경계를 건다. 쓰기 도구를 허용한 살펴보기(ADR-082)는
 * 커넥터 판정과 Control Plane MCP 의 경계가 넓어진다. 경계는 {@code docs/features/proactive/proactive/flow.md} 의 「읽기 경계」 가 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProactiveCheckGuard {

    private final ProactiveCheckRepository checks;
    private final LiveProperties<ProactiveCheckProperties> properties;
    private final ConversationRepository conversations;
    private final HermesConnectorClient installs;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    /** 브리핑 설정을 가진 {@code task} 가 구현한다. 그 구현이 이 판정을 쓰는 빈에 기대도 순환하지 않게 부를 때 꺼낸다. */
    private final ObjectProvider<BriefingDelegateGuides> delegateGuides;


    /** 그 실행의 트리 루트가 살펴보기 turn 인가. */
    public boolean isCheckTree(AgentExecution execution) {
        return checks.existsByRootExecutionId(execution.treeRootId());
    }


    /** 그 실행의 트리 루트가 사건 살펴보기 turn 인가(ADR-20261105 / event-watch). */
    public boolean isEventTree(AgentExecution execution) {
        return checks.existsByRootExecutionIdAndTrigger(execution.treeRootId(), CheckTrigger.EVENT);
    }


    /** 그 실행의 트리 루트가 아침 브리핑 turn 인가(ADR-20261130 / morning-briefing). 브리핑 트리만 다른 에이전트에 맡긴다. */
    public boolean isBriefingTree(AgentExecution execution) {
        return checks.existsByRootExecutionIdAndTrigger(execution.treeRootId(), CheckTrigger.BRIEFING);
    }


    /**
     * 그 실행의 트리 루트가 맡길 일 탭의 비서 제안 turn 인가(ADR-20261208 / task-suggestions). 이 트리는 넘기기와 승인 줄을 만들지 않고 Hermes 내장 도구를 모두
     * 막는다. 넘기기 줄을 만드는 입구가 이 판정 하나로 막는다.
     */
    public boolean isSuggestTree(AgentExecution execution) {
        return isSuggestRoot(execution.treeRootId());
    }


    /** 그 루트 실행이 비서 제안 turn 인가. 실행 줄 대신 루트 번호를 든 입구(플러그인 넘기기 기록)가 쓴다. */
    public boolean isSuggestRoot(Long rootExecutionId) {
        return rootExecutionId != null && checks.existsByRootExecutionIdAndTrigger(rootExecutionId, CheckTrigger.TASK_SUGGEST);
    }


    /** 그 실행의 트리 루트가 시작할 때 고른 맡길 곳으로 맡기는 계기(아침 브리핑, 비서 제안)인가. 맡긴 자식의 중지는 종료 리스너가 맡는다. */
    public boolean choosesDelegatesTree(AgentExecution execution) {
        return checks.existsByRootExecutionIdAndTriggerIn(execution.treeRootId(), Set.of(CheckTrigger.BRIEFING, CheckTrigger.TASK_SUGGEST));
    }


    /**
     * 그 실행의 트리 루트가 기억 작업 turn(처음 채우기, 하루 정리, 프로필 처음 나누기)인가(ADR-20261203 / personal-knowledge, ADR-20261204 / memory-job-runs). 이 트리는
     * 기억 도구 밖의 도구를 모두 막는다.
     */
    public boolean memoryJobTree(AgentExecution execution) {
        return checks.existsByRootExecutionIdAndTriggerIn(execution.treeRootId(), CheckTrigger.MEMORY_JOBS);
    }


    /**
     * 그 실행이 하루 정리 트리면 그 실행이 다루는 collection 을 낸다. 아니면 빈 값이다. 이 트리의 기억 도구와 조립은 그 에이전트가 받는 collection 대신 이 값
     * 하나를 쓴다(ADR-20261204 / memory-job-runs).
     */
    public Optional<String> organizeCollectionOf(AgentExecution execution) {
        return checkOf(execution)
            .filter(check -> check.trigger() == CheckTrigger.MEMORY_ORGANIZE)
            .map(ProactiveCheck::targetCollection);
    }


    /**
     * 그 사용자의 오늘(서비스 시간대) 하루 정리가 쓸 수 있는 루트 실행 번호다. 어제 시작해 자정을 넘겨 도는 실행도 넣는다. 하루 정리 트리는 맡기기를 받지 않아 루트 실행만
     * 기억을 쓴다. 하루 상한은 이 실행들이 {@link #organizeDayStart()} 뒤에 남긴 기록으로 센다(설계 DECISION23).
     */
    public Set<Long> organizeRootsToday(Long userId) {
        return checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, organizeDayStart().minus(Duration.ofDays(1))).stream()
            .map(ProactiveCheck::rootExecutionId)
            .filter(Objects::nonNull)
            .collect(Collectors.toUnmodifiableSet());
    }


    /** 하루 정리의 오늘 시작(서비스 시간대 자정)이다. */
    public Instant organizeDayStart() {
        return clock.instant().atZone(serviceTime.zone()).toLocalDate().atStartOfDay(serviceTime.zone()).toInstant();
    }


    /** 그 profile 의 에이전트로 도는 사건 살펴보기나 아침 브리핑, 기억 작업, 비서 제안이 있는가. 도구 판정이 풀지 못한 session 을 그동안만 막는다. */
    public boolean eventRunningOn(String profileName) {
        return checks.existsOnProfile(profileName, CheckTrigger.EVENT, CheckStatus.RUNNING)
            || suggestRunningOn(profileName)
            || checks.existsOnProfile(profileName, CheckTrigger.BRIEFING, CheckStatus.RUNNING)
            || checks.existsOnProfile(profileName, CheckTrigger.KNOWLEDGE_SEED, CheckStatus.RUNNING)
            || checks.existsOnProfile(profileName, CheckTrigger.PROFILE_SEED, CheckStatus.RUNNING)
            || organizeRunningOn(profileName);
    }


    /** 그 profile 의 에이전트로 도는 비서 제안이 있는가. 바깥에 닿는 안전 목록 도구의 질의가 풀지 못한 session 을 그동안 막는다. */
    public boolean suggestRunningOn(String profileName) {
        return checks.existsOnProfile(profileName, CheckTrigger.TASK_SUGGEST, CheckStatus.RUNNING);
    }


    /** 그 profile 의 에이전트로 도는 하루 정리가 있는가. 바깥에 닿는 안전 목록 도구의 질의가 풀지 못한 session 을 그동안 막는다. */
    public boolean organizeRunningOn(String profileName) {
        return checks.existsOnProfile(profileName, CheckTrigger.MEMORY_ORGANIZE, CheckStatus.RUNNING);
    }


    /**
     * 아침 브리핑이나 비서 제안 트리에서 그 에이전트에게 맡겨도 되는가. 시작할 때 고른 맡길 곳에 있고, 요청자가 주인이고 기본 비서가 아닌(트리 루트의 에이전트와 다른) 에이전트이고 그 profile 에 판정 plugin 이 있어야
     * 한다. 맡은 실행의 위험한 도구는 그 판정이 막는다. 설치 상태를 읽지 못하면 맡기지 않는다.
     */
    public boolean briefingDelegateAllowed(AgentExecution origin, Agent target) {
        Optional<ProactiveCheck> check = checkOf(origin);
        if (check.isEmpty() || !check.get().trigger().choosesDelegates() || check.get().agentId().equals(target.id())
            || !Objects.equals(target.ownerUserId(), check.get().userId())
            || (check.get().delegateAgentIds() != null && !check.get().delegateAgentIds().contains(target.id()))) {
            return false;
        }
        try {
            return installs.readToolGuard(target.hermesProfile());
        } catch (RuntimeException ex) {
            return false;
        }
    }


    /**
     * 아침 브리핑 트리가 맡기는 글이면 그 에이전트에 붙은 켜진 서비스의 사용자 지침 구역을 뒤에 붙인다. 지금 설정을 다시 읽는다. 브리핑 트리가 아니거나 지침이 없으면
     * 글 그대로다. 지침을 읽지 못하면 로그만 남기고 그대로 맡긴다. 지침은 품질 문제이고 안전 경계가 아니다(briefing-personalization 설계).
     */
    public String withBriefingGuides(AgentExecution origin, Agent target, String task) {
        Optional<ProactiveCheck> check = checkOf(origin);
        if (check.isEmpty() || check.get().trigger() != CheckTrigger.BRIEFING) {
            return task;
        }
        try {
            return task + ProactiveCheckInstructions.delegatedGuides(delegateGuides.getObject().of(check.get().userId(), target.id()));
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑의 서비스 지침을 맡기는 글에 붙이지 못했다 userId={} agentId={}", check.get().userId(), target.id(), ex);
            return task;
        }
    }


    /**
     * 살펴보기 트리에서 그 에이전트에게 맡겨도 되는가. 사건 실행과 기억 작업 트리는 맡기지 않는다. 아침 브리핑과 비서 제안은 {@link
     * #briefingDelegateAllowed} 를 따른다. 단추와 매일 깨우기 트리는 그 에이전트의 profile 에 도구 판정 plugin 이 있을 때만 맡긴다. 맡은
     * 실행의 셸 기록과 되묻기 막기를 지키는 장치가 그 plugin 하나이기 때문이다. 설치 상태를 읽지 못하면 맡기지 않는다.
     */
    public boolean delegateAllowed(AgentExecution origin, Agent target) {
        Optional<ProactiveCheck> check = checkOf(origin);
        if (check.isEmpty()) {
            return true;
        }
        CheckTrigger trigger = check.get().trigger();
        if (trigger.choosesDelegates()) {
            return briefingDelegateAllowed(origin, target);
        }
        if (trigger == CheckTrigger.EVENT || trigger.memoryJob()) {
            return false;
        }
        try {
            return installs.readToolGuard(target.hermesProfile());
        } catch (RuntimeException ex) {
            return false;
        }
    }


    /** 그 루트 실행 번호 가운데 아침 브리핑 루트인 것이다. 기억 판정이 「사람이 묻지 않은 turn」 에서 뺀다(spec DECISION50). */
    public Set<Long> briefingRoots(Collection<Long> rootIds) {
        return rootIds.isEmpty() ? Set.of() : Set.copyOf(checks.findRootExecutionIdsByTrigger(rootIds, CheckTrigger.BRIEFING));
    }


    /** 그 대화가 그 살펴보기의 점검 대화인가. 쓰기 도구를 허용한 살펴보기의 결과물 쓰기를 그 대화로 묶는다(ADR-082). */
    public boolean isCheckConversation(ProactiveCheck check, UUID conversationPublicId) {
        return conversations
            .findById(check.conversationId())
            .map(Conversation::publicId)
            .filter(conversationPublicId::equals)
            .isPresent();
    }


    /**
     * 그 실행이 속한 살펴보기. 살펴보기 트리가 아니면 빈 값이다. 위임 판정이 그 살펴보기의 상태를 보고, 커넥터 판정과 Control Plane
     * MCP 는 이 줄 하나로 트리인지와 쓰기 허용을 함께 본다.
     */
    public Optional<ProactiveCheck> checkOf(AgentExecution execution) {
        return checks.findByRootExecutionId(execution.treeRootId());
    }


    /** 살펴보기 트리 하나에서 맡길 수 있는 위임 자식 수. 끝난 자식도 센다. */
    public int maxDelegations() {
        return properties.current().maxDelegations();
    }
}
