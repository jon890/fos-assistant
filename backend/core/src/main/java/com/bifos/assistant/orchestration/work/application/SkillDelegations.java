package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.modelchoice.application.dto.AcceptedQuota;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.orchestration.delegation.application.DelegationRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.delegation.application.dto.RunInput;
import com.bifos.assistant.orchestration.delegation.domain.Handoff;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.nextturn.application.SkillDelegationQuestions;
import com.bifos.assistant.chat.nextturn.application.dto.SkillDelegationQuestion;
import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationRun;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationStarted;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationTarget;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 전문 에이전트의 스킬을 비서 대화에서 맡긴다(docs/features/chat/assistant-hub/spec.md 의 REQ10, DECISION6, DECISION10, DECISION26, DECISION27).
 *
 * <p>{@code /} 목록에 보일 스킬을 주고, 고른 스킬을 대화 turn 없이 하위 작업 하나인 일로 맡긴다(docs/features/agent/multi-task-card/design.md 의
 * 「맡기는 도구」). 실행은 부모 없는 위임 실행이고 결과는 일의 결과 답으로 전한다. 예약 작업 지시의 {@code /에이전트 이름 · 스킬} 도 같은 실행을 쓴다. 맡길 수 있는
 * 에이전트는 {@code agent_list} 와 같은 기준(요청자가 쓸 수 있고 켜짐)에서 기본 비서를 뺀 것이다. 차례와 값은
 * {@code docs/features/chat/assistant-hub/design.md} 의 「PR3」 이 갖는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SkillDelegations {
    private static final Duration START_POLL = Duration.ofMillis(50);
    private final AgentService agents;
    private final PrimaryAgents primaryAgents;
    private final SkillCommandCatalog skillCommands;
    private final SkillService skillService;
    private final ConversationEntry entry;
    private final SkillDelegationQuestions questions;
    private final DelegationRuns runs;
    private final DelegationRunner runner;
    private final ExecutionQuestions executionQuestions;
    private final ExecutionDeliveryWriter executionMarks;
    private final AgentExecutionRepository executions;
    private final ExecutionOutputs outputs;
    private final WorkMembership membership;
    private final SubtaskScheduler scheduler;
    private final DelegatedSubtaskRepository subtasks;
    private final LiveProperties<DelegationProperties> properties;
    private final DelegatedModelTiers delegatedTiers;
    private final ModelTierService modelTiers;
    private final SharedQuotaGate quotaGate;
    private final RoomConversations rooms;
    private final ConversationAccess conversations;


    /**
     * 맡길 수 있는 전문 에이전트와 그 켜진 스킬이다. 비서의 {@code /} 목록과 같게 화면 스킬 목록에 보이는 스킬(Hermes 기본 스킬은 뺀다) 가운데
     * 켜졌고 커맨드로 부를 수 있는 이름만 둔다. 스킬이 없는 에이전트는 뺀다. 스킬 목록을 읽지 못한 에이전트도 빼고 경고 로그만 남긴다. 한
     * 에이전트가 실패해도 목록 전체를 막지 않기 위해서다.
     *
     * <p>이름이 「에이전트 · 스킬」 글로 다시 읽히지 않거나 같은 이름의 에이전트가 둘 이상이면 뺀다. 화면의 항목이 같은 글이라 어느 쪽인지
     * 고를 수 없고, 예약 작업 지시도 그 이름으로 정하지 못한다(설계 DECISION8).
     */
    public List<SkillDelegationTarget> targets(CurrentUser user) {
        List<Agent> candidates = delegable(user);
        Map<String, Long> sameName = candidates.stream().collect(Collectors.groupingBy(Agent::name, Collectors.counting()));
        List<SkillDelegationTarget> found = new ArrayList<>();
        for (Agent agent : candidates) {
            if (!DelegatedSkillCommand.readsBack(agent.name()) || sameName.get(agent.name()) > 1) {
                continue;
            }
            List<SkillDelegationTarget.Skill> names;
            try {
                names = listedSkills(skillService.commandList(agent));
            } catch (RuntimeException ex) {
                log.warn("맡길 스킬 목록을 읽지 못해 그 에이전트를 뺐다 agent={}", agent.code(), ex);
                continue;
            }
            if (!names.isEmpty()) {
                found.add(new SkillDelegationTarget(agent.code(), agent.name(), names));
            }
        }
        return found;
    }


    /**
     * 사람이 고른 스킬을 맡긴다. 대화, 에이전트, 스킬을 차례로 보고, 질문을 남긴 뒤 하위 작업 하나인 일로 저장해 줄을 세운다. 자리가 없어도 거절하지
     * 않는다. 첫 실행은 차례 정하기가 시작하고 그 실행을 질문에 연결한다. 대화 turn 잠금은 잡지 않는다.
     *
     * @param conversationId 이어 쓸 대화. 없으면 기본 대화
     * @param agentCode 맡을 에이전트. 글의 에이전트 이름이 그사이 바뀌어도 이 코드로 정한다
     * @param text {@code /<에이전트 이름> · <스킬> [나머지]}
     * @param source 글을 누가 만들었는가
     */
    public SkillDelegationStarted delegate(CurrentUser user, Long conversationId, String agentCode, String text, TextSource source) {
        DelegatedSkillCommand command = DelegatedSkillCommand.parse(text)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "the text must start with /<agent> · <skill>"));
        if (conversationId != null) {
            entry.requireWritable(user, conversationId);
        }
        Agent agent = agents.requireStartable(user, agentCode);
        if (primaryAgents.of(user).map(Agent::id).filter(agent.id()::equals).isPresent()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "use /<skill> for the primary assistant");
        }
        requireSkill(agent, command);
        // 자리가 없어도 거절하지 않고 하위 작업 하나인 일로 줄을 선다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」)
        // 줄을 서는 동안 대화의 계정을 바꾸거나 한도를 다 써도 받을 때 정한 계정으로 끝낸다(usage-daily-quota 설계 "스킬 맡기기"). 거절하면 질문도 남기지 않는다
        Long target = conversationId != null ? conversationId : rooms.findOrCreate(user).id();
        AcceptedQuota accepted = quotaGate.accept(user, List.of(agent), delegatedTiers.accept(user, target, agent));
        SkillDelegationQuestion question = questions.ask(user, target, text, source);
        Long workId;
        try {
            workId = scheduler.create(user.id(), question.conversation().id(), null, question.messageId(), "skill:" + question.messageId(),
                List.of(new NewSubtask(command.command().name(), agent.id(), command.command().hermesInput(), List.of(), List.of())), accepted.account());
        } catch (RuntimeException ex) {
            questions.withdraw(question);
            throw ex;
        }
        quotaGate.accepted(user, accepted);
        return new SkillDelegationStarted(question.conversation(), startedExecution(workId));
    }


    /**
     * 차례를 받은 줄의 첫 실행 번호다. 시작은 가상 스레드가 하므로 실행 줄이 붙을 때까지 제출 상한만큼 짧게 본다. 차례를 받지 못하고 줄을 섰으면 기다리지
     * 않고 비운다.
     */
    private Long startedExecution(Long workId) {
        long deadline = System.nanoTime() + properties.current().submitTimeout().toNanos();
        while (true) {
            DelegatedSubtask line = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
            boolean starting = line.status() == SubtaskStatus.RUNNING && line.currentExecutionId() == null;
            if (!starting || System.nanoTime() >= deadline) {
                return line.currentExecutionId();
            }
            try {
                Thread.sleep(START_POLL);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }


    /**
     * 예약 작업의 지시로 맡기고 끝날 때까지 그 스레드에서 돌린다. 에이전트는 이름으로 찾는다. 같은 이름이 둘이면 찾지 못한 것으로 본다. 실행은 사람이
     * 없는 실행으로 적는다.
     *
     * @param evaluation 품질 평가가 만든 예약 작업이다
     * @return 끝난 실행의 상태와 답
     * @throws ApiException 에이전트가 없으면 {@code AGENT_NOT_FOUND}, 스킬이 켜져 있지 않으면 {@code SKILL_COMMAND_UNKNOWN}. 발화가
     * 실패로 닫힌다. 하루 한도를 다 썼으면 아무것도 남기지 않고 {@code SHARED_QUOTA_EXHAUSTED} 다
     */
    public SkillDelegationRun runScheduled(CurrentUser user, Long conversationId, String notice, String text, ModelTier tier, boolean evaluation) {
        DelegatedSkillCommand command = DelegatedSkillCommand.parse(text)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "the text must start with /<agent> · <skill>"));
        List<Agent> named = delegable(user).stream().filter(agent -> agent.name().equals(command.agentName())).toList();
        if (named.size() != 1) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no single delegable agent has that name");
        }
        Agent agent = named.getFirst();
        requireSkill(agent, command);
        return runScheduledFor(user, conversationId, notice, agent, text, command.command().rest(), command.command().hermesInput(), tier, evaluation);
    }


    /**
     * 플러그인이 선언한 정기 작업을 그 에이전트에게 그 스킬로 맡기고 끝날 때까지 돌린다(docs/features/proactive/spending-review/design.md 의 「발화」).
     * 에이전트를 이름이 아니라 부르는 쪽이 바인딩으로 고른다. 질문 글과 Hermes 입력을 따로 받아, 실행 시각 같은 입력 꼬리를 기본 대화에 남기지
     * 않는다.
     *
     * @throws ApiException 스킬이 켜져 있지 않으면 {@code SKILL_COMMAND_UNKNOWN}. 발화가 실패로 닫힌다
     */
    public SkillDelegationRun runScheduledOn(
        CurrentUser user, Long conversationId, String notice, Agent agent, String skill, String question, String hermesInput, ModelTier tier,
        boolean evaluation) {
        if (!skillCommands.enabledNames(agent).contains(skill)) {
            throw new ApiException(ErrorCode.SKILL_COMMAND_UNKNOWN, "this agent has no enabled skill with that name");
        }
        return runScheduledFor(user, conversationId, notice, agent, question, question, hermesInput, tier, evaluation);
    }


    /** @param instruction 스킬 이름과 서버가 붙인 글을 뺀 사용자의 지시. 관련 기억을 이 글로 고른다. 없으면 빈 글이다 */
    private SkillDelegationRun runScheduledFor(
        CurrentUser user, Long conversationId, String notice, Agent agent, String text, String instruction, String hermesInput, ModelTier tier,
        boolean evaluation) {
        SharedQuotaDecision quota = quotaGate.before(user, agent, evaluation ? StartKind.EVALUATION : StartKind.UNATTENDED,
            () -> modelTiers.resolveAutomatic(user, conversations.requireOwn(user, conversationId), agent, tier));
        if (!runs.tryAcquire(properties.current().maxActive())) {
            throw new ApiException(ErrorCode.USER_BUSY, "too many delegations are running");
        }
        SkillDelegationQuestion question;
        try {
            question = questions.askScheduled(user, conversationId, notice, text);
        } catch (RuntimeException ex) {
            runs.release();
            throw ex;
        }
        Handoff handoff = new Handoff();
        // 이 실행도 사용자에게 물으면 하위 작업이 되어 열린 연결 카드를 기다린다. 필요 없는 카드를 스스로 닫게 한다
        RunInput input = RunInput.withNote(hermesInput, AgentDelegationService.CONNECTION_NOTE).askedAs(instruction).judged(quota);
        runner.runUnparented(user, question.conversation(), agent, input, newKey(agent), tier, true, evaluation, linkQuestion(question, true), handoff);
        if (!handoff.rowCreated()) {
            throw failureOf(handoff);
        }
        AgentExecution ended = executions.findById(handoff.execution().id()).orElseThrow();
        boolean asked = ended.status() == ExecutionStatus.SUCCEEDED && membership.inWork(ended.id());
        return new SkillDelegationRun(ended.id(), ended.status(), asked ? null : outputs.open(ended), asked);
    }


    /** 화면 스킬 목록에 보이고 켜졌으며 커맨드로 부를 수 있는 이름이다. {@code skills} toolset 이 꺼졌으면 비어 있다. web 의 {@code commandSkillNames} 와 같다. */
    private static List<SkillDelegationTarget.Skill> listedSkills(SkillList list) {
        if (!list.skillsToolsetEnabled()) {
            return List.of();
        }
        return list.skills().stream()
            .filter(SkillListItem::enabled)
            .filter(item -> item.source() != SkillSource.HERMES)
            .filter(item -> SkillCommand.parse("/" + item.name()).map(command -> command.name().equals(item.name())).orElse(false))
            .map(item -> new SkillDelegationTarget.Skill(item.name(), item.description()))
            .sorted(Comparator.comparing(SkillDelegationTarget.Skill::name))
            .toList();
    }


    /** 요청자가 맡길 수 있는 에이전트다. 쓸 수 있고 켜진 에이전트에서 기본 비서를 뺀다. 연결이 만든 예약 작업도 이 안에서 맡을 곳을 고른다. */
    public List<Agent> delegable(CurrentUser user) {
        Optional<Long> primary = primaryAgents.of(user).map(Agent::id);
        return agents.readableBy(user).stream().filter(agent -> primary.filter(agent.id()::equals).isEmpty()).toList();
    }


    private void requireSkill(Agent agent, DelegatedSkillCommand command) {
        if (!skillCommands.enabledNames(agent).contains(command.command().name())) {
            throw new ApiException(ErrorCode.SKILL_COMMAND_UNKNOWN, "this agent has no enabled skill with that name");
        }
    }


    /** 실행 줄에 질문을 잇는다. 그래야 지난 {@code @} 맡김처럼 질문 아래 맡김 줄이 그려진다. 예약이면 사람이 없는 실행으로도 적는다. */
    private Consumer<AgentExecution> linkQuestion(SkillDelegationQuestion question, boolean unattended) {
        return execution -> {
            executionQuestions.link(execution.id(), question.messageId());
            if (unattended) {
                executionMarks.markUnattended(execution.id());
            }
        };
    }


    /** 맡기기마다 새 키다. 같은 요청을 다시 받는 일이 없어 무작위 값으로 만든다. */
    private static DelegationKey newKey(Agent agent) {
        String nonce = UUID.randomUUID().toString();
        return DelegationKey.of(agent.hermesProfile(), "skill-delegation", nonce, nonce);
    }


    private static ApiException failureOf(Handoff handoff) {
        if (handoff.failure() instanceof ApiException api) {
            return api;
        }
        return new ApiException(ErrorCode.HERMES_UNAVAILABLE, "the delegation could not start");
    }
}
