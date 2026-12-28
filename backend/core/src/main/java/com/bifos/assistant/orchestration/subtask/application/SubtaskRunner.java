package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationRunner;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.application.dto.PickedModel;
import com.bifos.assistant.orchestration.delegation.application.dto.RunInput;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.orchestration.delegation.domain.Handoff;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.reply.application.port.ResumeRecords;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.DelegationFailureText;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskPlans;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 차례 정하기({@link SubtaskScheduler})가 고른 하위 작업의 한 번 시도를 가상 스레드에서 끝까지 돌린다. 그 시도에 보낼 글(지시와 앞 결과, 이어 가기 글)도 여기서 만든다(docs/features/agent/multi-task-card/design.md
 * 의 「차례 정하기」). 실행 줄이 생기면 그 끝은 {@link SubtaskScheduler#onDelegationFinished} 가 옮긴다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubtaskRunner {

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskAttempts attempts;
    private final DelegationRuns runs;
    private final DelegationRunner runner;
    private final ChildExecutionRunner children;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    /** 구현이 위층({@code task})에 있고 그 구현이 다시 하위 작업을 읽으므로 쓸 때 꺼낸다. */
    private final ObjectProvider<ResumeRecords> resumeRecords;
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ExecutionOutputs outputs;
    private final ExecutionQuestions executionQuestions;
    private final SubtaskTexts texts;
    private final SubtaskPlans plans;
    private final SentTextAttachments sentTexts;
    private final AttachmentService attachments;
    private final WorkViews views;
    private final SubtaskWaits waits;
    private final BrowserTurns browserTurns;
    private final DelegatedAskResumes resumes;
    private final LiveProperties<DelegationProperties> properties;
    private final UnattendedOrigins origins;


    /**
     * 하위 작업 하나를 끝까지 돌린다. 서버 전체 자리는 차례 정하기가 얻었고, 실행을 넘기면 실행 스레드가 돌려준다. 실행 줄이 생기면 그 끝은
     * {@link SubtaskScheduler#onDelegationFinished} 가 옮긴다.
     */
    void runSubtask(Long userId, Long subtaskId) {
        boolean handedOff = false;
        Instant startedAt = null;
        try {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.RUNNING) {
                return;
            }
            // 이 시도를 시작한 시각이다. 훑기가 새 시도를 시작했으면 아래 전이가 그 시도를 바꾸지 않는다.
            startedAt = subtask.updatedAt();
            Optional<Conversation> conversation = conversations.findByIdAndUserIdAndDeletedAtIsNull(subtask.conversationId(), userId);
            Optional<AppUser> owner = users.findById(userId);
            if (conversation.isEmpty() || owner.isEmpty()) {
                attempts.endBeforeRun(userId, subtaskId, SubtaskStatus.STOPPED, startedAt);
                return;
            }
            CurrentUser user = new CurrentUser(
                owner.get().id(), owner.get().email(), owner.get().displayName(), owner.get().groupId(), owner.get().role());
            // 답했지만 아직 이어 가지 않은 손자 질문이 있으면 이번 시도는 그 손자 session 으로 손자 에이전트를 돌린다(docs/features/agent/delegated-ask/
            // design.md 의 「손자의 질문」). 부모는 물은 손자의 부모라 하위 작업 자신의 실행으로 세지 않는다.
            Optional<DelegatedAskRow> grandchild = resumes.nextGrandchild(subtask);
            Long originId = grandchild.map(DelegatedAskRow::getParentExecutionId).orElse(subtask.originExecutionId());
            AgentExecution origin = originId == null ? null : executions.findById(originId).orElse(null);
            Agent agent = startableAgent(user, grandchild.map(DelegatedAskRow::getAgentId).orElse(subtask.agentId()));
            // 맡긴 답이 없는 일(사람이 / 스킬로 맡긴 일)은 질문 메시지만 있고 부모 없이 돈다(설계 「맡기는 도구」 의 / 스킬 맡기기)
            boolean unparented = subtask.promoted() || grandchild.isEmpty() && subtask.originExecutionId() == null;
            if (agent == null || origin == null && !unparented) {
                String cause = agent == null ? "맡을 에이전트를 사용할 수 없다" : "맡긴 실행을 찾지 못했다";
                attempts.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt, row -> views.recordStartFailure(row, cause));
                return;
            }
            // 입력은 데이터베이스를 읽어 실패할 수 있다. 다 만든 뒤에만 서버 전체 자리를 실행 스레드에 넘긴다.
            RunInput input = withUnconfirmedPayment(subtask,
                grandchild.map(row -> RunInput.of(grandchildInput(subtask, row))).orElseGet(() -> inputOf(subtask, agent)));
            Optional<WorkPlan> plan = grandchild.isEmpty() && subtask.plannedAt() != null ? plans.read(subtask) : Optional.empty();
            if (plan.map(WorkPlan::withUserMessage).orElse(false) && attempts.resumeSince(subtask) == null) {
                var original = sentTexts.handOver(userId, subtask.conversationId(), subtask.originExecutionId(), agent.code(),
                    "사용자에게 원문을 넘기지 못했다고 알린다");
                if (!original.accepted()) {
                    Consumer<DelegatedSubtask> record = row -> views.recordStartFailure(row, original.message());
                    if ("NOT_SAVED".equals(original.code())) {
                        attempts.failBeforeRun(userId, subtaskId, startedAt, record);
                    } else {
                        attempts.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt, record);
                    }
                    return;
                }
                // 원문을 붙여 다시 맡긴 단계는 저장한 지시에 이미 안내가 있다. 두 번 붙이면 서로 다른 파일을 둘 다 원본으로 쓰라고 하게 된다. 위의 권한 확인은 그때도 한다
                if (!SentTextHandover.hasNotice(texts.task(subtask))) {
                    input = input.prefixed(original.prefix());
                }
            }
            input = input.on(grandchild.map(row -> grandchildModel(row, origin)).orElseGet(() -> modelOf(subtask)));
            Handoff handoff = new Handoff();
            RunSession session = grandchild
                .map(row -> new RunSession(Objects.requireNonNullElse(row.getRuntimeSessionId(), row.getHermesSessionId()), row.getHermesSessionId()))
                .orElseGet(() -> new RunSession(subtask.runtimeSessionId(), subtask.correlationSessionId()));
            Consumer<AgentExecution> onRowCreated = onRowCreated(userId, subtask, unparented);
            // 압축으로 Hermes 가 다른 session 을 돌려주면 다음 시도가 그 session 으로 보낸다(설계 「하위 작업 줄」 의 session 두 칸). 손자 이어 가기는
            // 줄의 session 이 아니라 손자 session 으로 돌았으므로 줄을 바꾸지 않는다.
            Consumer<String> onSession = grandchild.isPresent()
                ? next -> {
                }
                : next -> attempts.replaceRuntimeSession(subtaskId, subtask.runtimeSessionId(), next);
            RunOrigin known = new RunOrigin(
                subtask.startedFromUnattendedWork(origins::fromUnattendedWork), subtask.viewOnly(origins::viewOnly), subtask.evaluation());
            AgentExecution current = subtask.currentExecutionId() == null ? null : executions.findById(subtask.currentExecutionId()).orElse(null);
            StartKind kind = startKind(subtask, current, unparented, grandchild.isPresent());
            input = input.following(grandchild.map(DelegatedAskRow::getExecutionId)
                .orElseGet(() -> kind == StartKind.CONTINUATION ? subtaskExecutions.findLastOwnSinceQueued(subtaskId) : null));
            input = input.onAccount(grandchild.isEmpty() && subtask.runsAsAccepted()
                ? AcceptedAccount.of(subtask.quotaScope(), subtask.modelCategory()) : null);
            handedOff = true;
            if (unparented) {
                runner.runUnparented(
                    user, conversation.get(), agent, input, keyOf(subtask), null, false, session, onRowCreated, onSession, handoff,
                    subtask.promoted(), subtask.promoted() && grandchild.isPresent() ? subtask.id() : null,
                    known, kind);
            } else {
                runner.run(
                    user, conversation.get(), origin, agent, input, keyOf(subtask), false, session, onRowCreated, onSession, handoff,
                    known, kind);
            }
            if (!handoff.rowCreated()) {
                afterNoRow(userId, subtaskId, startedAt, handoff.failure());
            }
        } catch (RuntimeException ex) {
            log.warn("하위 작업을 시작하지 못했다 subtaskId={}", subtaskId, ex);
            if (!handedOff && startedAt != null) {
                attempts.failBeforeRun(userId, subtaskId, startedAt, row -> views.recordStartFailure(row, "실행을 준비하지 못했다"));
            }
        } finally {
            if (!handedOff) {
                runs.release();
            }
        }
    }


    /**
     * 이 시도의 시작 종류다. 사람의 고침으로 다시 줄 세운 줄은 지금 실행 번호가 남아 있어도 고친 turn 이 새로 맡긴 일이라, 지금 실행이 마지막으로 줄 선 뒤에 시작했을 때만 앞 실행을
     * 잇는다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류").
     *
     * @param current 줄의 지금 실행. 아직 돈 적이 없으면 null
     * @param unparented 맡긴 답 없이 도는 일. 사람이 맡길 때 이미 판정했다
     * @param grandchild 답을 받은 손자 질문을 잇는 시도
     */
    static StartKind startKind(DelegatedSubtask subtask, AgentExecution current, boolean unparented, boolean grandchild) {
        boolean accepted = subtask.runsAsAccepted() || unparented && subtask.currentExecutionId() == null;
        boolean ranSinceQueued = current != null && !current.startedAt().isBefore(subtask.queuedAt());
        return grandchild || accepted || ranSinceQueued ? StartKind.CONTINUATION : StartKind.PART_OF_RUN;
    }


    /** 이 줄에 적힌 고른 단계다. 없으면 null 이고 부모를 따른다. 부모 없이 도는 일은 그 일을 맡긴 실행의 범주에서 그 단계를 찾는다. 맡길 때 확인한 범주와 같다. */
    private PickedModel modelOf(DelegatedSubtask subtask) {
        return subtask.modelTier() == null ? null
            : new PickedModel(subtask.modelTier(), DelegatedSubtask.categoryExecutionIdOf(subtasks.findByWorkIdOrderBySeqAsc(subtask.workId())));
    }


    /**
     * 손자를 이어 갈 단계다. 손자는 줄이 없어 고른 단계가 앞 실행에만 남아 있다. 앞 실행의 단계가 부모와 다르면 맡기며 고른 것이라 그 단계로 잇고, 같으면 부모를
     * 따른다.
     */
    private PickedModel grandchildModel(DelegatedAskRow row, AgentExecution parent) {
        String asked = executions.findById(row.getExecutionId()).map(AgentExecution::modelTier).orElse(null);
        ModelTier tier = DelegatedModelTiers.tierOf(asked);
        return tier == null || parent == null || asked.equals(parent.modelTier()) ? null : new PickedModel(tier, parent.id());
    }


    /** 실행 줄이 생기면 이 시도에 붙인다. 붙지 못하면 제출 전에 멈춘다. 맡긴 답이 없는 일의 첫 실행은 질문에 연결해 지난 @ 맡김처럼 질문 아래 맡김 줄이 그려진다. */
    private Consumer<AgentExecution> onRowCreated(Long userId, DelegatedSubtask subtask, boolean unparented) {
        boolean firstRun = subtask.currentExecutionId() == null;
        return execution -> {
            if (!attempts.attach(userId, subtask.id(), execution.id(), subtask.updatedAt())) {
                log.warn("하위 작업에 붙지 못한 실행을 제출 전에 멈춘다 subtaskId={} executionId={}", subtask.id(), execution.id());
                runs.markStopping(execution);
            } else if (unparented && firstRun && subtask.questionMessageId() != null) {
                executionQuestions.link(execution.id(), subtask.questionMessageId());
            }
        };
    }


    /** 실행 줄을 만들기 전에 끝났다. 사용자 한도에 닿았거나 같은 키가 먼저 있으면 다시 줄 서고, 그 밖은 상한 안에서 한 번 더 한 뒤 실패다. */
    private void afterNoRow(Long userId, Long subtaskId, Instant startedAt, RuntimeException failure) {
        if (DelegationRuns.isUserBusy(failure) || failure instanceof DataIntegrityViolationException) {
            attempts.requeue(userId, subtaskId, startedAt);
        } else {
            attempts.failBeforeRun(userId, subtaskId, startedAt, row -> views.recordStartFailure(row, "실행 기록을 만들지 못했다"));
        }
    }


    /** 맡은 에이전트를 요청자가 지금도 쓸 수 있으면 그 에이전트다. 지워졌거나 꺼졌으면 null 이다. */
    private Agent startableAgent(CurrentUser user, Long agentId) {
        try {
            return agents.findById(agentId).map(agent -> children.startableAgent(user, agent.code())).orElse(null);
        } catch (ApiException ex) {
            log.info("하위 작업의 에이전트를 쓸 수 없다 agentId={} code={}", agentId, ex.code());
            return null;
        }
    }


    /**
     * 이번 시도의 위임 키다. {@code DelegationKey} 가 64자리 16진수만 받아 {@code subtask:<번호>:<시작 시각>} 의 SHA-256 을 쓴다. 시작 시각은
     * 줄을 {@code RUNNING} 으로 바꾼 {@code updated_at} 이라 시도마다 다르다.
     */
    static DelegationKey keyOf(DelegatedSubtask subtask) {
        Instant startedAt = subtask.updatedAt();
        long micros = startedAt.getEpochSecond() * 1_000_000L + startedAt.getNano() / 1_000L;
        return new DelegationKey(Sha256.hex("subtask:" + subtask.id() + ":" + micros));
    }


    static final String RESULTS_HEADER = "앞 작업이 끝났다. 아래 결과를 받아 위 일을 한다.";
    /** 손자 이어 가기 실행의 결과 앞에 둔다. */
    static final String GRANDCHILD_RESULT = "맡긴 실행(%s)이 답을 받아 이어 간 결과";
    /** 손자 이어 가기 실행이 실패했을 때 넘긴다. */
    static final String GRANDCHILD_FAILED = "맡긴 실행(%s)이 이어 가다 실패했다. %s. 같은 일을 고쳐 한 번만 다시 맡기거나 직접 한다.";
    /**
     * 맡은 에이전트가 자기 자리를 아는 첫머리다. 맡기는 쪽의 글은 "담당" 을 남처럼 부를 수 있어, 이 말이 없으면 맡은 에이전트가 자신을 맡기는 쪽으로 읽고 보고 없이 글로만
     * 끝낸다. 일을 시작하거나 다시 하는 입력에 붙인다. 보고를 부를 때는 여기에만 적고, 채우는 법은 {@link #REPORT_NOTE} 가 갖는다.
     */
    static final String ROLE_HEADER = "[맡은 하위 작업] 지금 이 실행은 사용자와 대화하는 비서가 너에게 맡긴 하위 작업이다. 아래 글에서 담당이나 맡은 에이전트라고 부르는 쪽이 바로 너다. "
        + "네 답은 사용자가 아니라 맡긴 비서가 읽는다. 일을 끝내기 직전과, 승인, 질문, 로그인으로 멈추기 직전에 agent_report(mcp__fos_assistant__agent_report)를 한 번 불러 결과를 알린다. "
        + "목표를 이루지 못했을 때도 부른다. 글로만 쓰고 끝내면 보고하지 않은 것이다.";
    /**
     * 실패했거나 목표를 이루지 못한 시도 뒤에 다시 하는 시도의 머리다. 뒤에 앞 시도가 못 한 까닭({@link WorkViews#failureOf})을 붙인다(설계 「실패한 하위
     * 작업 다시 하기」).
     */
    static final String RETRY_HEADER = "아래에 사용자의 답이나 승인 결과가 있으면 그것대로 이어 간다. 앞 시도가 이 일을 끝내지 못해 한 번 더 한다. "
        + "아래 까닭이 사용자가 정할 일이면 먼저 ask_user 로 묻는다. 물을 수 없거나 다른 방법으로 해도 같은 것이면 일을 진행하지 않고 같은 까닭으로 다시 보고한다. 아니면 같은 방법을 그대로 되풀이하지 말고 다른 방법으로 한다. "
        + "이번에도 못 하면 agent_report 의 achieved 를 false 로 두고 무엇을 해 봤고 왜 못 했는지 적는다. "
        + "앞 시도가 신청, 등록, 취소 등을 이미 제출했을 수 있으면 다시 제출하지 않는다. 내역을 읽어 앞 시도가 한 일이 반영된 것이 보이면(신청은 이번 것이 있음, 취소와 삭제는 사라졌거나 취소됨) 됐다고, 보이지 않거나 읽지 못하면 achieved 를 비우고 verified 를 false 로 두어 확인하지 못했다고 보고한다. "
        + "제출하기 전에 멈춘 것이 분명할 때만 이어서 제출한다. 결제와 돈을 내는 예매는 그 지시를 따른다.";
    /**
     * 결과를 모르는 결제가 있는 채 이어 가는 실행의 맨 앞에 둔다. 뒤에 결제마다의 사실({@link SubtaskWaits#unconfirmedPayment})을 붙인다. 두 번 결제하지 않게 하는 안내라
     * 다시 한 횟수나 {@link #RETRY_HEADER} 와 상관없이 늘 준다.
     */
    static final String UNCONFIRMED_PAYMENT_HEADER = "아래는 결과를 모르는 결제다. 이 결제는 다시 결제하거나 구매하지 않는다.";
    /** 다시 실행할 때 넘길 끝난 기다림이 없으면 보내는 글이다. 같은 session 이라 맡은 에이전트가 앞 맥락을 안다. */
    static final String RESUME_FALLBACK = "사용자가 기다리던 단계를 마쳤다. 멈춘 단계부터 이어서 한다.";
    /** 브라우저 차례에 막혀 멈췄다가 차례가 와 이어 갈 때 보내는 글이다(설계 「멈춤과 조용한 이어 가기」). */
    static final String BROWSER_TURN_RESUME = "브라우저 차례가 왔다. 멈춘 단계부터 이어 간다.";
    /** 맞는 스킬을 먼저 읽으라는 말과 결과 보고를 채우는 법이다. 언제 부르는지는 {@link #ROLE_HEADER} 가 갖는다. 맡기는 쪽은 플러그인에 든 스킬의 이름을 모르므로 여기서 알린다(설계 「맡은 에이전트의 결과 보고(PR2)」). 이어 가는 입력에는 붙이지 않는다. 같은 session 에 남아 있다. */
    static final String REPORT_NOTE = "일을 시작하기 전에 내 스킬 목록에서 이 일에 맞는 스킬을 찾아 skill_view 로 읽는다. 위에 할 일이 자세히 적혀 있어도 먼저 읽는다. "
        + "agent_report 에는 결과 한 줄(summary)과 바꾼 칸을 남긴다. 찾아보기나 정리도 최종 보고에는 summary 와 achieved 를 넣는다. "
        + "목표를 이뤘으면 achieved 를 true 로 둔다. 조회와 비교가 목표라면 확인한 사실과 근거를 넘기고 확인하지 못한 항목을 분명하게 밝히는 것으로 조사를 마친다. 조회 자체가 막혀 전달할 자료가 전혀 없거나 첨부를 읽지 못해 등록하지 않은 경우처럼 목표로 한 동작을 하지 못하면 반드시 false 로 둔다. 다만 조회가 목표이고 읽은 스킬이 확인하지 못했다는 답도 끝난 답으로 정했으면 true 로 둔다. "
        + "신청, 등록, 취소 등을 이미 제출했고 내역에 없거나 내역을 읽지 못해 확인만 못 했으면 false 가 아니라 achieved 를 비우고, verified 를 false 로 두고, summary 와 결과 글에 무엇을 제출했고 무엇을 확인하지 못했는지 적는다. false 로 두면 서버가 일을 다시 시켜 두 번 제출될 수 있다. 결제와 돈을 내는 예매는 그 지시를 따른다. "
        + "제출한 뒤 마감이나 접수 실패처럼 되지 않은 것이 보여도 achieved 를 비우고 verified 를 false 로 두고, 본 상태를 evidence 에 적는다. "
        + "사이트에서 쓴 것이 된 것을 읽어 확인했으면 verified 를 true 로 둔다. 볼 내역이 없는 사이트에서 완료 문구를 봤으면 true 로 두고 내역이 아니라 완료 문구였다고 적는다. evidence 에는 본 곳과 본 상태를, 확인하지 못했으면 까닭을 한 줄로 적고, 결과 글에 직접 볼 링크를 적는다. evidence 에 이름, 주소, 주문 번호 같은 개인 식별 값은 적지 않는다. 사이트에서 쓰지 않은 일과 결제면 verified 와 evidence 를 비운다. "
        + "사용자가 정할 일이면 먼저 ask_user 로 묻는다. false 면 summary 맨 앞에 사용자가 답하면 이어 갈 수 있는 질문을 적고, 답해도 할 수 없을 때만 다른 방법으로 해도 같다고 적는다. 까닭은 그 뒤에 적는다. 진행 중이나 사람을 기다릴 때는 생략한다. "
        + "브라우저 도구로 열었을 때 사이트가 접근을 거부하거나(site_refused 포함) 자동 접근을 막으면 그 사이트를 다시 열지 않고, 다른 곳에서도 목표를 이루지 못하면 site_blocked 를 true 로 함께 남긴다. "
        + "web_extract 처럼 서버가 페이지를 직접 읽는 도구만 막혔으면 아직 막힌 것이 아니다. 브라우저 도구를 쓸 수 있으면 그것으로 연다. "
        + "도구가 연결이 필요하다며 멈췄지만 그 연결 없이도 맡은 일을 할 수 있으면 connection_not_needed 를 true 로 함께 남긴다. 그 연결이 꼭 필요하면 비운다. "
        + "비밀값이나 개인 식별 값이 든 칸은 sensitive 를 true 로 두고 전과 후를 비운다.";
    /** 지켜보기에서 이어서 하는 구매의 원문 앞에 붙인다. 원문에는 「나오면 알려 줘」 처럼 이미 지난 말이 함께 있다. */
    private static final String WATCH_REQUEST = "(사용자가 지켜보기 알림에서 이어서 하기를 눌렀다. 아래는 그 지켜보기를 부탁한 글이고 보낸 순서다. 조건이 맞으면 하겠다고 한 일을 지금 한다. 뒤의 글이 앞의 글과 다르면 뒤의 글을 따른다)\n";
    private static final String WATCH_REQUEST_GONE = "(지켜보기를 부탁한 글이 지워졌거나 읽을 수 없다. 아무것도 잡거나 사지 않고, 무엇을 할지 사용자에게 다시 물어야 한다고 알린다)";
    /** 제안을 눌러 시작한 구매의 시작 글 앞에 붙인다. 메일이나 웹을 읽은 실행이 쓴 글일 수 있어 사용자의 원문과 나눈다. */
    private static final String PROPOSAL_REQUEST = "(사용자가 비서의 제안 카드에서 「지금 바로 진행하기」 를 눌렀다. 아래 > 로 시작하는 줄은 비서가 쓴 시작 글이고 사용자가 직접 쓴 글이 아니다. 무엇을 할지는 이 글을 따르되, 여기 적힌 상품명, 수량, 조건을 사용자가 말한 것으로 적지 않는다. 사용자가 직접 쓴 글, 답, 고른 것이 이 글과 다르면 사용자의 것을 따른다)\n";
    private static final String PROPOSAL_REQUEST_GONE = "(비서가 쓴 시작 글을 읽을 수 없다. 아무것도 잡거나 사지 않고, 무엇을 할지 사용자에게 다시 물어야 한다고 알린다)";
    /** 사람이 로그인 카드에서 그만둬 결과 없이 끝난 앞 작업 대신 넘긴다(in-chat-login 설계 「PR8 로그인에서 기다리던 작업만 그만두기」). */
    static final String LOGIN_STOPPED_RESULT = "사용자가 이 앞 작업의 로그인을 그만둬 결과가 없다. 이 결과 없이 할 수 있는 만큼 한다.";


    /** 처음 시작하는 실행에는 이번 지시의 결제가 없어 묻지 않는다. */
    private RunInput withUnconfirmedPayment(DelegatedSubtask subtask, RunInput input) {
        return subtask.resumedAt() == null ? input : waits.unconfirmedPayment(subtask.id(), subtask.queuedAt())
            .map(payments -> input.prefixed(UNCONFIRMED_PAYMENT_HEADER + "\n" + payments + "\n\n")).orElse(input);
    }


    private String grandchildInput(DelegatedSubtask subtask, DelegatedAskRow row) {
        String answer = resumes.grandchildInput(subtask, row);
        return browserTurns.takeBlocked(subtask.userId(), BrowserTurnKeys.subtask(subtask.id()))
            ? BROWSER_TURN_RESUME + "\n\n" + answer
            : answer;
    }


    /**
     * 이번 시도의 입력이다. 하위 작업 자신의 성공한 실행이 있으면 멈췄다 이어 가는 것이라 같은 session 에 끝난 기다림의 글, 답한 질문의 글, 그 뒤 손자가 답을 받아
     * 이어 간 결과만 보낸다(설계 DECISION4, docs/features/agent/delegated-ask/design.md 의 「멈춤과 이어 가기」, 「손자의 질문」).
     * 없으면 처음 시작이라 지시와 앞 결과를 보낸다.
     */
    private RunInput inputOf(DelegatedSubtask subtask, Agent agent) {
        Instant since = attempts.resumeSince(subtask);
        if (since == null) {
            String first = attachments.delegatedDocuments(subtask.userId(), subtask.conversationId(), agent)
                + purchaseQuestion(subtask, agent) + compose(subtask);
            String resumed = subtask.resumedAt() == null ? "" : waits.resumeInput(subtask.id(), subtask.queuedAt());
            // 기본 재시도 상한은 한 번이다. 앞서 성공한 실행이 없으므로 첫 시도에서 받은 답을 함께 넘긴다.
            String answered = subtask.retryCount() == 0 ? "" : resumes.resumeInput(subtask, null);
            // 앞 결과와 보고 안내, 원문 파일 안내는 관련 기억을 고르는 질문에 넣지 않는다
            return new RunInput(texts.task(subtask), String.join("\n\n", List.of(ROLE_HEADER, first, retryNote(subtask, false), resumed, answered).stream().filter(part -> !part.isBlank()).toList()));
        }
        // 이어 가는 실행이 브라우저를 다시 부르지 않고 끝나도 또 브라우저 대기로 멈추지 않게 막힌 표시를 여기서 지운다
        boolean browserTurn = browserTurns.takeBlocked(subtask.userId(), BrowserTurnKeys.subtask(subtask.id()));
        String waited = waits.resumeInput(subtask.id(), since);
        String answered = resumes.resumeInput(subtask, since);
        List<AgentExecution> grandchildren = subtaskExecutions.findGrandchildResumesSince(subtask.id(), since);
        String retry = retryNote(subtask, !waited.isBlank() || !answered.isBlank() || !grandchildren.isEmpty());
        List<String> parts = new ArrayList<>(List.of(retry.isBlank() ? "" : ROLE_HEADER, retry, waited, answered,
            resumes.unansweredInput(subtask, since, () -> waits.of(subtask.id(), since).purchaseChosenAt())));
        // 손자 결과를 모두 합쳐도 앞 결과 한 개의 상한을 넘지 않게 나눠 자른다.
        int maxChars = Math.max(1, properties.current().stepInputMaxChars() / Math.max(1, grandchildren.size()));
        for (AgentExecution resumed : grandchildren) {
            String name = agents.findById(resumed.agentId()).map(Agent::name).orElse("맡은 에이전트");
            String output = nonNull(outputs.open(resumed));
            String excerpt = output.isBlank() ? "" : "\n" + ExternalData.wrap(WorkViews.clip(output, maxChars));
            parts.add(resumed.status() == ExecutionStatus.SUCCEEDED
                ? GRANDCHILD_RESULT.formatted(name) + excerpt
                : GRANDCHILD_FAILED.formatted(name, DelegationFailureText.of(resumed.errorCode())) + excerpt);
        }
        String input = String.join("\n\n", parts.stream().filter(part -> !part.isBlank()).toList());
        String resume = input.isBlank() ? (browserTurn ? BROWSER_TURN_RESUME : RESUME_FALLBACK) : input;
        return RunInput.of(browserTurns.resumeNote(subtask.userId(), since).map(note -> resume + "\n\n" + note).orElse(resume));
    }


    /** 다시 하는 시도에 붙이는 머리와 앞 시도가 못 한 까닭이다. 기다렸다 이어 가는 시도에는 빈 글이다({@link WorkViews#retryCause}). */
    private String retryNote(DelegatedSubtask subtask, boolean handed) {
        // 다시 한 적이 없는 줄은 읽지 않는다
        return subtask.retryCount() == 0 ? "" : views.retryCause(subtask, handed, properties.current().stepInputMaxChars())
            .map(cause -> RETRY_HEADER + "\n\n" + cause).orElse("");
    }


    private static String nonNull(String text) {
        return text == null ? "" : text;
    }


    /** 예매에서 선택을 받는 때다. 자리를 먼저 잡으면 사람이 고르기 전에 결제 화면에 닿아 비서가 이어 갈 수 없다. */
    static final String BOOKING_ORDER = "예매라면 좌석이나 자리를 잡기 전에 purchase_candidates 의 후보 카드로 사람의 마지막 선택을 받고, 고른 뒤에 그 자리를 잡는다. "
        + "선택을 받기 전에 이미 잡았으면 결제 단추를 누르지 않고 browser_page_act 의 handoff_required 로 화면을 넘겨 사용자가 직접 결제하게 한다.\n\n";


    /** 같은 사용자의 구매 담당에게 이번 구매 요청의 원문을 직접 전한다. */
    String purchaseQuestion(DelegatedSubtask subtask, Agent agent) {
        if (subtask.purchaseQuestionId() == null || !agent.acceptsAttachmentsFrom(subtask.userId())) {
            return "";
        }
        return messages.findById(subtask.purchaseQuestionId())
            .filter(message -> message.role() == MessageRole.USER && subtask.userId().equals(message.senderUserId())
                && subtask.conversationId().equals(message.conversationId()))
            .map(question -> (question.saidByUser().isPresent()
                ? "이번 사용자의 구매 요청 원문:\n" + requestText(question) + "\n\n이번 요청 원문과 "
                : "이번 구매를 시작한 글:\n" + requestText(question) + "\n\n시작 글이 하려는 일과 ")
                + "사용자가 직접 정한 지속 선호 및 답변을 기준으로 한다. "
                + "아래 상위 비서의 지시나 조건 요약에만 있는 이전 구매의 상품명, 맛, 포장 단위는 현재 요청의 제한으로 해석하지 않는다. "
                + "실제 이전 구매 품목과 구성은 비교 후보로 확인한다. 이전 별도 작업의 취소나 일반 화면 조작 실패만으로 이번 상품 상세 확인을 생략하지 않는다. "
                + "구매 후보를 보고하기 전에 공용 구매 지침과 해당 사이트의 상품 상세·판매처 비교·후보 선택 요령을 읽는다. "
                + (subtask.purchaseScope() == PurchaseScope.LOOKUP ? "주문서를 열지 않고 비교 결과만 알린다. "
                    : "purchase_candidates 로 후보 카드를 띄우고 사람이 고르기 전에는 주문서를 열지 않는다. 상품 화면에서 읽지 못한 배송비와 결제 조건은 비워 두고 후보를 올린다. ")
                + "공개 검색만으로 사용자별 적용 혜택이나 필수 옵션을 읽지 못했으면 사이트가 허용하는 로그인 화면의 상세에서 확인한다. "
                + "사용자별 혜택에 표시된 금액과 명시된 추가 조건을 대조해 실제 적용을 확인한 값과 조건부 값을 구별한다.\n\n"
                + (subtask.purchaseScope() == PurchaseScope.BUY ? BOOKING_ORDER : ""))
            .orElse("");
    }


    /** 그 질문의 글이다. 지켜보기의 이어서 하기가 넣은 글은 저장해 둔 처음 부탁의 원문으로 바꾸고(condition-watch 설계 「이어서 하기」), 제안의 시작 글은 비서가 쓴 글이라고 표시한다. */
    private String requestText(ChatMessage question) {
        return question.sentParts() == null ? question.content()
            : question.sentParts().replacingModelText(question.content(), (ref, text) -> ref.watch() ? watchRequest(question, ref) : proposalRequest(text));
    }


    /** 줄마다 표시를 달아 비서의 글이 어디까지인지 분명히 한다. */
    private static String proposalRequest(String text) {
        return text.isBlank() ? PROPOSAL_REQUEST_GONE
            : PROPOSAL_REQUEST + text.lines().map(line -> "> " + line).collect(Collectors.joining("\n"));
    }


    private String watchRequest(ChatMessage question, ResumeRef ref) {
        ResumeRecords records = resumeRecords.getIfAvailable();
        List<String> request = records == null ? List.of() : records.requestOf(question.senderUserId(), question.conversationId(), ref);
        return request.isEmpty() ? WATCH_REQUEST_GONE : WATCH_REQUEST + String.join("\n\n", request);
    }


    /**
     * 맡은 에이전트에게 보낼 글이다(설계 「앞 결과 넘기기」). 지시와 보고 안내 뒤에 앞 하위 작업마다 이름과 결과를 붙인다. 결과는 결과 실행의 답이고, 그 실행이
     * 끝난 뒤 끝난 그 하위 작업 안의 위임 답이 있으면 함께 넣는다. 다른 에이전트가 외부 글을 읽어 쓴 것이라 {@link ExternalData} 로 감싸고 하나마다
     * 길이 상한에서 자른다. 로그인을 그만둬 결과 없이 끝난 앞 작업은 {@link #LOGIN_STOPPED_RESULT} 를 넘긴다. 저장하지 않고 시작할 때마다 만든다.
     */
    String compose(DelegatedSubtask subtask) {
        String conditions = subtask.plannedAt() == null ? "" : plans.read(subtask).map(WorkPlan::conditions)
            .filter(value -> !value.isBlank())
            .map(value -> subtask.purchaseQuestionId() == null
                ? "\n\n사용자가 시작 전에 정한 조건: " + value + ". 이 조건으로 하고 같은 조건을 다시 묻지 않는다."
                : "\n\n상위 비서가 요약한 조건과 사용자가 시작 전에 답한 조건: " + value + ". 원문 및 사용자 답변을 우선하고 같은 조건을 다시 묻지 않는다.")
            .orElse("");
        String task = texts.task(subtask) + conditions + "\n\n" + REPORT_NOTE;
        List<Long> dependsOn = subtask.dependsOn();
        if (dependsOn.isEmpty()) {
            return task;
        }
        int maxChars = properties.current().stepInputMaxChars();
        StringBuilder input = new StringBuilder(task).append("\n\n").append(RESULTS_HEADER);
        subtasks.findAllById(dependsOn).stream()
            .sorted(Comparator.comparingInt(DelegatedSubtask::seq))
            .forEach(previous -> {
                input.append("\n\n## ")
                    .append(texts.name(previous))
                    .append('\n')
                    .append(previous.status() == SubtaskStatus.STOPPED ? LOGIN_STOPPED_RESULT
                        : ExternalData.wrap(WorkViews.clip(views.resultOf(previous), maxChars)));
                if (previous.status() == SubtaskStatus.SUCCEEDED) {
                    // 앞 작업이 확인하지 못한 제출을 뒤 작업이 다시 하지 않게 한다
                    views.reportFact(previous).ifPresent(fact -> input.append("\n보고: ").append(fact));
                }
                views.paymentFacts(previous).ifPresent(fact -> input.append("\n결제: ").append(fact));
            });
        return input.toString();
    }
}
