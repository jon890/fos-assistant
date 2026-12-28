package com.bifos.assistant.chat.turn.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.DELEGATION_TARGETS;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelchoice.application.dto.OfferedTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.service.TurnModels;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 대화 turn 의 지시문 끝에 맡길 수 있는 다른 에이전트와 그 서비스를 넣는다(docs/features/agent/agent-team/flow.md 「비서에서 뗀 서비스 맡기기」).
 *
 * <p>{@code agent_list} 를 부르지 않으면 모델은 다른 에이전트가 무엇을 가졌는지 모른다. 비서에서 뗀 서비스의 일을 받으면 그 서비스 도구가
 * 없으니 {@code web_search} 같은 내장 도구로 대신 찾고 끝낸다. 그래서 {@code agent_list} 와 같은 값(이름, 소개, 서비스, 스킬)을 지시문에
 * 미리 넣고 맡기는 편이 정확하다는 것을 함께 적는다. 맡길지, 다른 도구로 대신할지는 모델이 정한다(spec DECISION22). 사용자가 문제를 말해 고칠 일이 생긴
 * 경우와 도구 설명이 이 에이전트에서 부르지 말라는 도구를 맡기는 조건은 {@code docs/features/agent/infer-and-continue/spec.md} 의 DECISION4 다.
 *
 * <p>글은 {@code delegation-targets} 지시문이 갖는다. 읽기에 실패해도 turn 을 막지 않는다. 구역을 빼고 경고 로그만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DelegationTargetsInstructions {
    /** 구역에 넣는 에이전트 수의 상한이다. 넘는 에이전트는 {@code agent_list} 로 본다. */
    static final int MAX_TARGETS = 20;

    /** 로그인과 구매 문장이다. 그 글을 옮길 때 함께 옮긴다(docs/features/admin/shared-instructions/design.md 의 「옮기는 PR」 순서 9, 10). */
    static final String LOGIN_IN_WORK = "맡은 일이 로그인 화면을 만나면 맡은 에이전트가 일 카드에서 사용자에게 로그인을 받고 이어 간다.";
    static final String PURCHASE_SCOPE_FIRST = "신규 구매 요청은 후보 조회나 주문서 준비도 agent_delegate_steps 의 purchase_scope 로 먼저 맡긴다. "
        + "외부 화면이나 주문 내역은 구매 범위를 등록한 뒤에 읽는다. 로그인 확인도 범위를 등록한 뒤에 한다. "
        + "구매 추천을 맡기면 반복 구매의 이전 주문 내역부터 비교하고 다른 포장과 묶음, 할인과 적립 조건을 실제 상세에서 확인하도록 task 에 적는다. 비교한 목록과 추천 근거, 필요한 다음 행동을 말한다. 후보 선택 전이나 주문·결제를 하지 않았다는 정상 대기 상태는 카드에 맡긴다.";

    private static final String SEPARATOR = "\n\n";

    private final AgentService agents;
    private final AgentCapabilitiesReader capabilitiesReader;
    private final TurnModels turnModels;


    /**
     * 지금 turn 의 에이전트를 뺀, 요청자가 맡길 수 있는 에이전트 구역을 지시문 끝에 더한다. 맡길 곳이 없으면 그대로 돌려준다.
     *
     * <p>더한 구역도 실행 기록의 문맥 길이에 든다. 공통 지침처럼 이 turn 의 모델이 받는 지시문이기 때문이다.
     *
     * @param quota 이 turn 의 하루 한도 판정. 없으면 null 이다
     */
    AssembledContext appendTo(
        AssembledContext context, CurrentUser user, Conversation conversation, Agent agent, TurnIntent intent, SharedQuotaDecision quota) {
        return appendTo(context, user, agent.id(), null, () -> offeredTiers(user, conversation, agent, intent, quota));
    }


    /** 맡길 곳을 {@code codes} 로 좁힌다. 아침 브리핑이 쓴다. */
    AssembledContext appendTo(
        AssembledContext context, CurrentUser user, Conversation conversation, Agent agent, TurnIntent intent, SharedQuotaDecision quota,
        List<String> codes) {
        return appendTo(context, user, agent.id(), codes, () -> offeredTiers(user, conversation, agent, intent, quota));
    }


    private AssembledContext appendTo(AssembledContext context, CurrentUser user, Long agentId, List<String> codes, Supplier<OfferedTiers> tiers) {
        String section;
        try {
            section = section(context.instructionSet(), user, agentId, codes, tiers);
        } catch (RuntimeException ex) {
            log.warn("delegation targets skipped agentId={} reason={}", agentId, ex.getClass().getSimpleName());
            return context;
        }
        if (section == null) {
            return context;
        }
        String base = context.instructions();
        String instructions = base == null || base.isBlank() ? section : base + SEPARATOR + section;
        return context.withInstructions(instructions);
    }


    /** 이 turn 이 맡길 때 고를 수 있는 단계다. 읽지 못하면 비운다. 단계 없이도 맡길 수 있어 맡길 곳은 그대로 넣는다. */
    private OfferedTiers offeredTiers(CurrentUser user, Conversation conversation, Agent agent, TurnIntent intent, SharedQuotaDecision quota) {
        try {
            return turnModels.offered(user, conversation, agent, TurnIntent.modelSource(intent), quota);
        } catch (RuntimeException ex) {
            log.warn("delegated model tiers skipped agentId={} reason={}", agent.id(), ex.getClass().getSimpleName());
            return new OfferedTiers(null, List.of());
        }
    }


    /**
     * 맡길 곳이 없으면 null 이다. 플러그인이 없어진 에이전트는 맡겨도 할 수 있는 일이 없으므로 뺀다.
     *
     * @param set 이 실행이 고른 지시문 한 벌
     * @param codes 맡길 곳을 좁힐 에이전트 코드. 좁히지 않으면 null 이다
     * @param tiers 맡길 때 고를 수 있는 모델 단계. 맡길 곳이 있을 때만 읽는다
     */
    String section(InstructionSet set, CurrentUser user, Long agentId, List<String> codes, Supplier<OfferedTiers> tiers) {
        List<Agent> readable = agents.readableBy(user).stream()
            .filter(agent -> !Objects.equals(agent.id(), agentId))
            .filter(agent -> codes == null || codes.contains(agent.code()))
            .toList();
        if (readable.isEmpty()) {
            return null;
        }
        Map<Long, AgentCapabilities> capabilities = capabilitiesReader.read(readable);
        List<Agent> all = readable.stream()
            .filter(agent -> !capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE).connectorRemoved())
            .toList();
        if (all.isEmpty()) {
            return null;
        }
        List<Agent> others = all.size() > MAX_TARGETS ? all.subList(0, MAX_TARGETS) : all;
        String login = AgentExecution.LAST_CHOICE_INTAKE ? PURCHASE_SCOPE_FIRST + "\n" + LOGIN_IN_WORK : LOGIN_IN_WORK;
        StringBuilder text = new StringBuilder(DELEGATION_TARGETS.heading()).append(SEPARATOR)
            .append(set.part(DELEGATION_TARGETS, "rules", Map.of("login", login))).append('\n');
        if (others.stream().anyMatch(agent -> !capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE).detachedConnectors().isEmpty())) {
            text.append(set.part(DELEGATION_TARGETS, "detached")).append('\n');
        }
        if (others.stream().anyMatch(agent -> !capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE).preparingConnectors().isEmpty())) {
            text.append(set.part(DELEGATION_TARGETS, "preparing")).append('\n');
        }
        OfferedTiers offered = tiers.get();
        if (!offered.isEmpty()) {
            text.append(set.part(DELEGATION_TARGETS, "tiers", Map.of("tiers", offered.describe(), "own", String.valueOf(offered.own())))).append('\n');
        }
        for (Agent agent : others) {
            text.append('\n').append(line(agent, capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE)));
        }
        if (codes == null && others.size() < all.size()) {
            text.append('\n').append(set.part(DELEGATION_TARGETS, "truncated"));
        }
        return text.toString();
    }


    /** 한 줄로 쓴다. 비어 있는 칸은 뺀다. 이름과 소개의 줄바꿈은 공백으로 바꾼다. */
    static String line(Agent agent, AgentCapabilities capabilities) {
        StringBuilder line = new StringBuilder("- [").append(agent.code()).append("] ").append(oneLine(agent.name()));
        if (agent.description() != null && !agent.description().isBlank()) {
            line.append(": ").append(oneLine(agent.description()));
        }
        List<String> parts = new ArrayList<>();
        if (!capabilities.connectors().isEmpty()) {
            parts.add("서비스: " + String.join(", ", capabilities.connectors()));
        }
        if (!capabilities.skills().isEmpty()) {
            parts.add("스킬: " + String.join(", ", capabilities.skills()));
        }
        if (!capabilities.detachedConnectors().isEmpty()) {
            parts.add("연결이 떨어짐: " + String.join(", ", capabilities.detachedConnectors()));
        }
        if (!capabilities.preparingConnectors().isEmpty()) {
            parts.add("준비하는 중: " + capabilities.preparingConnectors().stream()
                .map(preparing -> preparing.readyInMinutes() == null ? preparing.name() : preparing.name() + "(" + preparing.readyInMinutes() + "분)")
                .collect(Collectors.joining(", ")));
        }
        if (!parts.isEmpty()) {
            line.append(" (").append(String.join(" / ", parts)).append(')');
        }
        return line.toString();
    }


    private static String oneLine(String value) {
        return value.replaceAll("\\s+", " ").strip();
    }
}
