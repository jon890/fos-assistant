package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.watch.application.WatchChecks;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestChecks;
import com.bifos.assistant.proactive.check.briefing.application.BriefingChecks;
import com.bifos.assistant.proactive.check.memoryjob.application.service.MemoryJobChecks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.CheckConversations;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.purge.application.service.CheckRunSpots;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.context.application.AssistantNameInstructions;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.proactive.check.application.dto.CheckReadiness;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.CheckStatusView;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 먼저 살펴보기의 진입점이다(ADR-080). 진입 경로는 {@code docs/features/proactive/proactive/flow.md} 의 「진입점」 이 갖는다.
 *
 * <p>모든 경로가 먼저 요청자가 그 에이전트로 대화를 시작할 수 있는지 본다. 아니면 {@code AGENT_NOT_FOUND} 나
 * {@code AGENT_DISABLED} 이고 Hermes 를 부르지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProactiveCheckService {

    private final InstructionSets instructions;
    private final AgentService agents;
    private final ProactiveCheckReadiness readiness;
    private final CheckConversations checkConversations;
    private final CheckRunSpots spots;
    private final ProactiveCheckRunner runner;
    private final RoomConversations rooms;
    private final ProactiveCheckRepository checks;
    private final FollowUpService followUps;
    private final LiveProperties<ProactiveCheckProperties> properties;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ContextAssembler contextAssembler;
    private final AssistantNameInstructions assistantName;
    private final CheckResultParser parser;
    private final CheckAnswerRenderer renderer;
    private final CheckReportFactory reportFactory;
    private final CheckReports reports;
    private final CheckAnnouncements announcements;
    private final FollowUpSuggestions suggestions;
    private final ReactionLedger reactions;
    private final WakeMemoryRead wakeMemory;
    private final CheckPlugins plugins;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final ServiceTimeProperties serviceTime;
    private final BriefingChecks briefings;
    private final TaskSuggestChecks taskSuggests;
    private final WatchChecks watches;
    private final MemoryJobChecks memoryJobs;
    private final SharedQuotaGate quotaGate;
    private final ModelTierService modelTiers;


    /**
     * 살펴보기를 할 수 있는지와 요청자의 마지막 살펴보기를 읽는다.
     *
     * <p>준비 판정이 Hermes 를 부른다. 실패하면 그 예외를 그대로 올린다. 같은 에이전트를 쓰는 다른 사용자의 살펴보기는 읽지 않는다.
     */
    public CheckStatusView status(CurrentUser user, String agentCode) {
        Agent agent = agents.requireStartable(user, agentCode);
        CheckReadiness checked = readiness.check(agent);
        return new CheckStatusView(
            checked,
            checks.findFirstByUserIdAndAgentIdAndTriggerNotInOrderByIdDesc(user.id(), agent.id(), CheckTrigger.BACKGROUND_JOBS).orElse(null));
    }


    /**
     * 살펴보기를 새 점검 자리에서 시작한다. 결과는 끝난 뒤 기본 대화의 결과 메시지로 남는다.
     *
     * <p>잠금을 잡고 살펴보기 줄을 저장한 뒤 가상 스레드에서 turn 을 돌리고 곧바로 돌아온다. 막는 까닭, 같은 에이전트의 도는 살펴보기, 사용자
     * 자리의 거절은 그 전에 예외로 나간다. 자리를 만든 뒤 거절하면 그 자리를 지운다.
     *
     * @throws ApiException {@code AGENT_NOT_FOUND}, {@code AGENT_DISABLED}, {@code PROACTIVE_CHECK_UNAVAILABLE},
     * {@code USER_BUSY}, {@code CONVERSATION_BUSY}
     */
    public void start(CurrentUser user, String agentCode, CheckTrigger trigger) {
        wake(user, agentCode, trigger, false, ignored -> {
        });
    }


    /**
     * 예약 작업이 점검 줄을 자기 실행 기록에 연결하는 전용 진입점이다. 자기 {@code task_run}에 정확히 그 점검 줄을 연결하도록, Hermes 호출 전에 저장한 점검
     * 줄을 넘긴다.
     *
     * @param evaluation 품질 평가가 만든 예약 작업이다. 하루 한도에서 뺀다
     */
    public void startScheduled(CurrentUser user, String agentCode, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        wake(user, agentCode, CheckTrigger.SCHEDULED, evaluation, beforeRun);
    }


    private void wake(CurrentUser user, String agentCode, CheckTrigger trigger, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, agentCode);
        requireReady(readiness.check(agent));
        open(user, agent, new WakeCheck(instructions.current(), user, agent.id(), trigger, deps()), evaluation, beforeRun);
    }


    /**
     * 사건 감지가 새 항목으로 살펴보기를 연다(ADR-20261105 / event-watch). 계기는 {@code EVENT} 이고 에이전트의 쓰기 허용과 상관없이 읽기
     * 경계로 돈다. 새 점검 자리에서 돈다. 바쁘면 {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다.
     *
     * @param beforeRun 살펴보기 줄과 같은 트랜잭션에서 부른다. 확인 지점을 이 안에서 옮겨 둘이 어긋나지 않게 한다
     */
    public void startEvent(
        CurrentUser user, String agentCode, EventBatch batch, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, agentCode);
        requireReady(readiness.checkEvent());
        open(user, agent, new EventCheck(instructions.current(), user, agent.id(), batch, deps()), false, beforeRun);
    }


    /**
     * 아침 브리핑을 기본 대화에서 연다(ADR-20261130 / morning-briefing). 계기는 {@code BRIEFING} 이고 쓰기 허용 경계로 돌아 플러그인 쓰기는
     * 승인 카드가 된다. 위험한 도구는 도구 판정이 막는다. 읽지 않은 보고로 건너뛰지 않는다. 기본 대화가 없으면 만든다. 바쁘면
     * {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다.
     *
     * @param primaryCode 기본 비서의 code
     * @param delegates 맡길 수 있는 전문 에이전트의 번호와 code. 판정 plugin 을 확인한 것이다
     * @param evaluation 품질 평가가 연 브리핑이다. 하루 한도에서 뺀다
     */
    public void startBriefing(
        CurrentUser user, String primaryCode, List<Delegate> delegates, BriefingContext briefing, boolean evaluation,
        Consumer<ProactiveCheck> beforeRun) {
        openPrimary(user, primaryCode, briefings.of(delegates, briefing), evaluation, beforeRun);
    }


    /**
     * 개인 지식 처음 채우기(ADR-20261203 / personal-knowledge)나 프로필 처음 나누기({@code PROFILE_SEED})를 새 점검 자리에서 읽기 경계로 연다. 답, 보고, 무소식 줄,
     * 실패 알림 줄을 남기지 않는다. 바쁘면 {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다. {@code beforeRun} 은 살펴보기 줄과 같은 트랜잭션에서 진행 상태를 바꾼다.
     */
    public void startMemoryJob(CurrentUser user, String primaryCode, CheckTrigger trigger, Consumer<ProactiveCheck> beforeRun) {
        openPrimary(user, primaryCode, memoryJobs.of(trigger), false, beforeRun);
    }


    /**
     * 하루 정리를 처음 채우기처럼 새 점검 자리에서 읽기 경계로 연다. 영역 집합은 살펴보기 줄과 같은 트랜잭션에서 적는다(ADR-20261214 /
     * memory-organize-all-areas).
     *
     * @param collections 그 실행이 읽고 쓰는 영역 집합
     */
    public void startMemoryOrganize(
        CurrentUser user, String primaryCode, Set<String> collections, Consumer<ProactiveCheck> beforeRun) {
        Consumer<ProactiveCheck> recorded = check -> check.recordTargetCollections(collections);
        startMemoryJob(user, primaryCode, CheckTrigger.MEMORY_ORGANIZE, recorded.andThen(beforeRun));
    }


    /**
     * 할 일 화면 추천 탭의 비서 제안을 새 점검 자리에서 읽기 경계로 연다(ADR-20261208 / task-suggestions). 답, 보고, 무소식 줄, 실패 알림 줄을 남기지 않는다. 그날 돌거나 결과를 낸 제안 줄이 있으면 여는 자리의 잠금 안에서 {@code CONVERSATION_BUSY} 로, 자리가 없으면 {@code USER_BUSY} 로 거절한다.
     *
     * @param evaluation 품질 평가가 연 제안이다. 하루 한도에서 뺀다
     */
    public void startTaskSuggest(CurrentUser user, String primaryCode, List<Delegate> delegates, SuggestContext context, boolean evaluation) {
        openPrimary(user, primaryCode, taskSuggests.of(delegates, context), evaluation, check -> {
        });
    }


    /**
     * 지켜보는 일을 새 점검 자리에서 읽기 경계로 한 번 확인한다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). 답과 실패 알림 줄을 남기지 않고
     * 결과는 살펴보기 줄의 봉인 칸에 둔다. 자리가 없으면 {@code USER_BUSY} 로 거절한다. {@code beforeRun} 은 살펴보기 줄과 같은 트랜잭션에서 회차 줄을 잇는다.
     *
     * @param evaluation 품질 평가가 만든 지켜보기다. 하루 한도에서 뺀다
     */
    public void startWatch(
        CurrentUser user, String primaryCode, WatchContext context, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        openPrimary(user, primaryCode, watches.of(context), evaluation, beforeRun);
    }


    /** 줄 도구를 부르기 전에 대화와 사용자 자리만 확인한다. 실제 시작에서 다시 확인한다. */
    public boolean briefingRoomAvailable(CurrentUser user) {
        Long roomId = rooms.find(user.id()).map(Conversation::id).orElse(null);
        return turns.canOpenBackground(user.id(), roomId);
    }


    /** 기본 비서로 여는 종류의 공통 시작이다. */
    private void openPrimary(CurrentUser user, String primaryCode, CheckKind kind, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        open(user, agent, kind, evaluation, beforeRun);
    }


    private void open(CurrentUser user, Agent agent, CheckKind kind, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        if (kind.inRoom()) {
            Conversation room = rooms.findOrCreate(user);
            launch(user, agent, kind, evaluation, judgeQuota(user, room, agent, kind, evaluation), beforeRun, room);
            return;
        }
        if (kind.trigger().speaksFirst() && !evaluation && checkConversations.talking(turns.conversationsOf(user.id()))) {
            // 사용자의 대화가 도는 동안에는 먼저 살펴보지 않는다. 매일 깨우기는 다음 tick 에, 사건 감지는 다음 확인에 다시 본다
            throw new ApiException(ErrorCode.CONVERSATION_BUSY, "a conversation of this user is running");
        }
        // 자리를 만들기 전에 본다. 거절된 살펴보기는 아무것도 저장하지 않고, 건너뛴 까닭을 줄로 남기는 계기만 그 줄을 남긴다
        SharedQuotaDecision quota;
        boolean exhausted = false;
        try {
            quota = judgeQuota(user, null, agent, kind, evaluation);
        } catch (ApiException ex) {
            if (!SharedQuotaGate.stopped(ex) || !kind.trigger().recordsQuotaSkip()) {
                throw ex;
            }
            quota = null;
            exhausted = true;
        }
        SharedQuotaDecision judged = quota;
        CheckSkippedReason quotaSkip = exhausted ? CheckSkippedReason.SHARED_QUOTA_EXHAUSTED : null;
        // 살펴보기마다 새 점검 자리에서 돈다. 겹친 시작 판정과 살펴보기 줄 저장은 같은 사용자, 에이전트 잠금 안에서 한다
        checkConversations.openSpot(user, agent, () -> kind.busy(user.id(), () -> runningCheck(user.id(), agent.id())), spot -> {
            CheckSkippedReason skipped = kind.trigger() == CheckTrigger.SCHEDULED ? skippedReason(user.id(), agent.id(), evaluation) : null;
            if (skipped != null || quotaSkip != null) {
                skip(skipped != null ? skipped : quotaSkip, user, agent, kind.trigger(), spot, beforeRun);
            } else {
                launch(user, agent, kind, evaluation, judged, beforeRun, spot);
            }
            return spot.id();
        });
    }


    /**
     * 하루 한도를 살펴보기 하나에 한 번만 본다. 결과는 turn 까지 들고 간다. 사람이 단추로 열었으면 새 요청이고 나머지는 사람 없는 실행이다.
     *
     * @param conversation 돌 대화. 아직 자리를 만들지 않았으면 null 이다. 살펴보기는 대화의 모델 선택을 읽지 않는다
     */
    private SharedQuotaDecision judgeQuota(CurrentUser user, Conversation conversation, Agent agent, CheckKind kind, boolean evaluation) {
        StartKind start = kind.trigger().unattended() ? StartKind.UNATTENDED : StartKind.NEW_REQUEST;
        return quotaGate.before(user, agent, evaluation ? StartKind.EVALUATION : start,
            () -> modelTiers.resolveAutomatic(user, conversation, agent, null));
    }


    /** 매일 깨우기를 모델 없이 건너뛸 까닭이다. 없으면 null 이다. 품질 평가는 하루에 알리는 횟수를 보지 않는다. */
    private CheckSkippedReason skippedReason(Long userId, Long agentId, boolean evaluation) {
        if (!evaluation && announcements.limitReached(userId)) {
            return CheckSkippedReason.NOTICE_LIMIT;
        }
        return hasUnreadReport(userId, agentId) ? CheckSkippedReason.UNREAD_REPORT : null;
    }


    /** 모델을 부르지 않고 건너뛴다. 건너뛴 줄은 방금 만든 자리에 적고 그 자리는 바로 지운다. */
    private void skip(
        CheckSkippedReason reason, CurrentUser user, Agent agent, CheckTrigger trigger, Conversation spot, Consumer<ProactiveCheck> beforeRun) {
        try {
            ProactiveCheck skipped = ProactiveCheck.started(
                user.id(),
                agent.id(),
                spot.id(),
                trigger,
                writesAllowed(trigger),
                clock.instant());
            skipped.skip(reason, clock.instant());
            saveLinked(skipped, beforeRun);
        } finally {
            spots.closeUnused(spot.id());
        }
    }


    /** 그 사용자와 에이전트의 살펴보기가 돌고 있는가. 아침 브리핑은 기본 대화에서 돌고 비서 제안은 그날 줄 판정이 따로 묶어 세지 않는다. */
    private boolean runningCheck(Long userId, Long agentId) {
        return checks.existsByUserIdAndAgentIdAndStatusAndTriggerNotIn(userId, agentId, CheckStatus.RUNNING, CheckTrigger.UNCOUNTED_RUNNING);
    }


    /**
     * turn 잠금을 잡고 살펴보기 줄을 저장한 뒤 가상 스레드에서 turn 을 돌린다. 점검 자리면, 줄을 저장하기 전에 거절된 자리는 지우고 줄을 저장한 뒤
     * 실패한 자리는 정리기에 넘긴다. 살펴보기 줄이 그 자리를 가리켜 지울 수 없기 때문이다.
     */
    private void launch(
        CurrentUser user, Agent agent, CheckKind kind, boolean evaluation, SharedQuotaDecision quota, Consumer<ProactiveCheck> beforeRun,
        Conversation conversation) {
        boolean spot = !kind.inRoom();
        TurnHandle handle;
        try {
            handle = kind.trigger().unattended()
                ? turns.openBackground(user.id(), conversation.id())
                : turns.open(user.id(), conversation.id());
        } catch (RuntimeException ex) {
            if (spot) {
                checkConversations.deleteCreated(conversation.id());
            }
            throw ex;
        }
        ProactiveCheck check = null;
        try {
            check = saveLinked(startedCheck(user, agent, conversation.id(), kind), beforeRun);
            // 기본 대화의 session 은 사람의 turn 과 함께 쓰므로 살펴보기 수로 바꾸지 않는다. 하루 단위 요약이 바꾼다.
            boolean renew = spot && renewsSession(conversation);
            ProactiveCheckRun run = new ProactiveCheckRun(user, check, evaluation, quota, renew, kind, deps());
            backgroundTasks.start(
                "proactive-check-" + conversation.id(), () -> runner.run(user, conversation.id(), handle, run));
        } catch (RuntimeException | Error ex) {
            boolean cancelled = ex instanceof ApiException api && api.code() == ErrorCode.EVENT_WATCH_DISABLED;
            if (cancelled) {
                log.info("사건 감지가 꺼져 살펴보기 예약을 취소했다 conversationId={}", conversation.id());
            } else {
                log.warn("살펴보기를 시작하지 못했다 conversationId={}", conversation.id(), ex);
            }
            if (check != null) {
                markFailed(check, ErrorCode.INTERNAL_ERROR.name());
            }
            turns.close(handle);
            if (spot && check == null) {
                checkConversations.deleteCreated(conversation.id());
            } else if (spot) {
                spots.tryClose(conversation.id());
            }
            throw ex;
        }
    }


    private ProactiveCheck startedCheck(CurrentUser user, Agent agent, Long conversationId, CheckKind kind) {
        CheckTrigger trigger = kind.trigger();
        ProactiveCheck check = ProactiveCheck.started(user.id(), agent.id(), conversationId, trigger, writesAllowed(trigger), clock.instant());
        if (trigger.choosesDelegates()) {
            check.recordBriefingDelegates(kind.delegates().stream().map(Delegate::id).toList());
        }
        return check;
    }


    /**
     * 시작 종류가 실행의 경계를 정한다. 사건 감지, 기억 작업, 비서 제안은 항상 읽기로 돌고, 나머지는 쓰기를 허용한다. 브리핑의 플러그인 쓰기는 플러그인 판정이 따로
     * 막고(ConnectorPolicyService.checkBoundary) 제안으로만 남긴다.
     */
    private static boolean writesAllowed(CheckTrigger trigger) {
        return trigger != CheckTrigger.EVENT && !trigger.quiet();
    }


    /** 시작 전 점검을 통과해야 한다. 막는 까닭이 있으면 Hermes 를 부르기 전에 거절한다. */
    private static void requireReady(CheckReadiness checked) {
        if (!checked.available()) {
            throw new ApiException(
                ErrorCode.PROACTIVE_CHECK_UNAVAILABLE, "this agent cannot run a proactive check now");
        }
    }


    /** 그 사용자와 에이전트의 단추와 매일 깨우기 보고 가운데 열지 않은 것이 있는가. 사건 실행과 아침 브리핑의 보고는 보지 않는다. */
    private boolean hasUnreadReport(Long userId, Long agentId) {
        return checks.existsByUserIdAndAgentIdAndReportTextIsNotNullAndReportOpenedAtIsNullAndTriggerIn(
            userId, agentId, CheckTrigger.WAKE_TRIGGERS);
    }


    /** 점검 줄 저장과 예약 실행 줄 연결은 Hermes 호출보다 먼저 같은 짧은 트랜잭션에서 끝낸다. */
    private ProactiveCheck saveLinked(ProactiveCheck check, Consumer<ProactiveCheck> beforeRun) {
        return transactions.execute(status -> {
            ProactiveCheck saved = checks.saveAndFlush(check);
            beforeRun.accept(saved);
            return saved;
        });
    }


    /** 같은 루트 session 으로 보낸 살펴보기가 상한에 닿았으면 참이다. 루트 session 이 비었으면 바꾸지 않는다. */
    private boolean renewsSession(Conversation conversation) {
        String rootSession = conversation.hermesRootSessionId();
        return rootSession != null
            && checks.countByConversationIdAndHermesRootSessionId(conversation.id(), rootSession) >= properties.current().sessionMaxChecks();
    }


    private void markFailed(ProactiveCheck check, String errorCode) {
        try {
            check.fail(errorCode, 0, 0, clock.instant());
            checks.save(check);
        } catch (RuntimeException ex) {
            log.warn("시작하지 못한 살펴보기를 실패로 적지 못했다 checkId={}", check.id(), ex);
        }
    }


    private ProactiveCheckRun.Deps deps() {
        return new ProactiveCheckRun.Deps(properties, checks, followUps, suggestions, reactions, wakeMemory, plugins, messages, rooms, executions,
            contextAssembler, assistantName, parser, renderer, reportFactory, reports, chat, clock, backgroundTasks, serviceTime, transactions);
    }
}
