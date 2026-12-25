package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.application.dto.ProactiveCheckEnded;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.CheckConversations;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.purge.application.CheckRunSpots;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.context.application.AssistantNameInstructions;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.proactive.check.application.dto.CheckReadiness;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.EventCheckEnded;
import com.bifos.assistant.proactive.check.application.dto.CheckStatusView;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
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

    static final String FAILED_NOTICE = "살펴보기를 끝내지 못했어요. 잠시 뒤 다시 눌러 주세요";
    static final String BRIEFING_FAILED_NOTICE = "아침 브리핑을 끝내지 못했어요";

    private final AgentService agents;
    private final ProactiveCheckReadiness readiness;
    private final CheckConversations checkConversations;
    private final CheckRunSpots spots;
    private final RoomConversations rooms;
    private final BriefingFinish briefingFinish;
    private final ProactiveCheckRepository checks;
    private final FollowUpService followUps;
    private final LiveProperties<ProactiveCheckProperties> properties;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub hub;
    private final ConversationNotices notices;
    private final CheckResultMessages resultMessages;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ContextAssembler contextAssembler;
    private final AssistantNameInstructions assistantName;
    private final CheckResultParser parser;
    private final CheckAnswerRenderer renderer;
    private final CheckReportFactory reportFactory;
    private final CheckReports reports;
    private final ApplicationEventPublisher events;
    private final CheckFeedback feedback;
    private final FollowUpSuggestions suggestions;
    private final ReactionLedger reactions;
    private final WakeMemoryRead wakeMemory;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final ServiceTimeProperties serviceTime;
    private final MemoryOrganizing organizing;
    private final TaskSuggestResults taskSuggests;
    private final ProfileSeedTurns profileSeeds;
    private final WatchResults watchResults;
    private final BriefingWebOutcomes webOutcomes;
    private final BriefingWebServices webServices;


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
        open(user, agent, trigger, evaluation, beforeRun, null, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, null);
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
        open(user, agent, CheckTrigger.EVENT, false, beforeRun, batch, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, null);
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
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        open(user, agent, CheckTrigger.BRIEFING, evaluation, beforeRun, null, delegates, briefing, SuggestContext.EMPTY, null);
    }


    /**
     * 개인 지식 처음 채우기(ADR-20261203 / personal-knowledge)나 프로필 처음 나누기({@code PROFILE_SEED})를 새 점검 자리에서 읽기 경계로 연다. 답, 보고, 무소식 줄,
     * 실패 알림 줄을 남기지 않는다. 바쁘면 {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다. {@code beforeRun} 은 살펴보기 줄과 같은 트랜잭션에서 진행 상태를 바꾼다.
     */
    public void startMemoryJob(CurrentUser user, String primaryCode, CheckTrigger trigger, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        open(user, agent, trigger, false, beforeRun, null, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, null);
    }


    /**
     * 하루 정리를 처음 채우기처럼 새 점검 자리에서 읽기 경계로 연다. 영역과 영역 집합은 살펴보기 줄과 같은 트랜잭션에서 적는다(ADR-20261214 /
     * memory-organize-all-areas).
     *
     * @param collection 영역 하나만 보는 실행의 영역. 기본 비서가 받는 영역 전부를 보는 전체 실행은 null 이다
     * @param collections 그 실행이 읽고 쓰는 영역 집합
     */
    public void startMemoryOrganize(
        CurrentUser user, String primaryCode, String collection, Set<String> collections, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        Consumer<ProactiveCheck> recorded = check -> {
            check.recordTargetCollection(collection);
            check.recordTargetCollections(collections);
        };
        open(user, agent, CheckTrigger.MEMORY_ORGANIZE, false, recorded.andThen(beforeRun), null, List.of(), BriefingContext.EMPTY,
            SuggestContext.EMPTY, null);
    }


    /**
     * 할 일 화면 추천 탭의 비서 제안을 새 점검 자리에서 읽기 경계로 연다(ADR-20261208 / task-suggestions). 답, 보고, 무소식 줄, 실패 알림 줄을 남기지 않는다. 그날 돌거나 결과를 낸 제안 줄이 있으면 여는 자리의 잠금 안에서 {@code CONVERSATION_BUSY} 로, 자리가 없으면 {@code USER_BUSY} 로 거절한다.
     *
     * @param evaluation 품질 평가가 연 제안이다. 하루 한도에서 뺀다
     */
    public void startTaskSuggest(CurrentUser user, String primaryCode, List<Delegate> delegates, SuggestContext context, boolean evaluation) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        open(user, agent, CheckTrigger.TASK_SUGGEST, evaluation, check -> {
        }, null, delegates, BriefingContext.EMPTY, context, null);
    }


    /**
     * 지켜보는 일을 새 점검 자리에서 읽기 경계로 한 번 확인한다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). 답과 실패 알림 줄을 남기지 않고
     * 결과는 살펴보기 줄의 봉인 칸에 둔다. 자리가 없으면 {@code USER_BUSY} 로 거절한다. {@code beforeRun} 은 살펴보기 줄과 같은 트랜잭션에서 회차 줄을 잇는다.
     *
     * @param evaluation 품질 평가가 만든 지켜보기다. 하루 한도에서 뺀다
     */
    public void startWatch(
        CurrentUser user, String primaryCode, WatchContext context, boolean evaluation, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        open(user, agent, CheckTrigger.WATCH, evaluation, beforeRun, null, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, context);
    }


    /** 줄 도구를 부르기 전에 대화와 사용자 자리만 확인한다. 실제 시작에서 다시 확인한다. */
    public boolean briefingRoomAvailable(CurrentUser user) {
        Long roomId = rooms.find(user.id()).map(Conversation::id).orElse(null);
        return turns.canOpenBackground(user.id(), roomId);
    }


    private void open(
        CurrentUser user,
        Agent agent,
        CheckTrigger trigger,
        boolean evaluation,
        Consumer<ProactiveCheck> beforeRun,
        EventBatch event,
        List<Delegate> delegates,
        BriefingContext briefing,
        SuggestContext suggest,
        WatchContext watch) {
        if (trigger == CheckTrigger.BRIEFING) {
            Conversation room = rooms.findOrCreate(user);
            launch(user, agent, trigger, evaluation, beforeRun, event, delegates, briefing, suggest, watch, room);
            return;
        }
        // 살펴보기마다 새 점검 자리에서 돈다. 겹친 시작 판정과 살펴보기 줄 저장은 같은 사용자, 에이전트 잠금 안에서 한다. 비서 제안은 그날 줄로 본다
        // 지켜보기는 회차 줄이 겹치지 않게 묶고 동시에 도는 수는 백그라운드 자리가 막는다
        BooleanSupplier busy = switch (trigger) {
            case TASK_SUGGEST -> () -> taskSuggests.taken(user.id(), suggest.dayStart());
            case WATCH -> () -> false;
            default -> () -> runningCheck(user.id(), agent.id());
        };
        checkConversations.openSpot(user, agent, busy, spot -> {
            if (trigger == CheckTrigger.SCHEDULED && hasUnreadReport(user.id(), agent.id())) {
                skipUnread(user, agent, spot, beforeRun);
            } else {
                launch(user, agent, trigger, evaluation, beforeRun, event, delegates, briefing, suggest, watch, spot);
            }
            return spot.id();
        });
    }


    /** 열지 않은 보고가 있어 매일 깨우기를 건너뛴다. 건너뛴 줄은 방금 만든 자리에 적고 그 자리는 바로 지운다. */
    private void skipUnread(CurrentUser user, Agent agent, Conversation spot, Consumer<ProactiveCheck> beforeRun) {
        try {
            ProactiveCheck skipped = ProactiveCheck.started(
                user.id(),
                agent.id(),
                spot.id(),
                CheckTrigger.SCHEDULED,
                true,
                clock.instant());
            skipped.skip(CheckSkippedReason.UNREAD_REPORT, clock.instant());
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
        CurrentUser user,
        Agent agent,
        CheckTrigger trigger,
        boolean evaluation,
        Consumer<ProactiveCheck> beforeRun,
        EventBatch event,
        List<Delegate> delegates,
        BriefingContext briefing,
        SuggestContext suggest,
        WatchContext watch,
        Conversation conversation) {
        boolean spot = trigger != CheckTrigger.BRIEFING;
        TurnHandle handle;
        try {
            handle = trigger.unattended()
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
            check = saveLinked(startedCheck(user, agent, conversation.id(), trigger, delegates), beforeRun);
            // 기본 대화의 session 은 사람의 turn 과 함께 쓰므로 살펴보기 수로 바꾸지 않는다. 하루 단위 요약이 바꾼다.
            boolean renew = spot && renewsSession(conversation);
            ProactiveCheckRun run = new ProactiveCheckRun(
                user, agent.id(), check, evaluation, renew, event, delegates.stream().map(Delegate::code).toList(), briefing, suggest, watch, deps());
            backgroundTasks.start(
                "proactive-check-" + conversation.id(), () -> runCheck(user, conversation.id(), handle, run));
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


    private ProactiveCheck startedCheck(CurrentUser user, Agent agent, Long conversationId, CheckTrigger trigger,
        List<Delegate> delegates) {
        // 시작 종류가 실행의 경계를 정한다. 사건 감지, 기억 작업, 비서 제안은 항상 읽기로 돌고, 나머지는 쓰기를 허용한다. 브리핑의 플러그인 쓰기는
        // 플러그인 판정이 따로 막고(ConnectorPolicyService.checkBoundary) 제안으로만 남긴다.
        boolean writesAllowed = trigger != CheckTrigger.EVENT && !trigger.quiet();
        ProactiveCheck check = ProactiveCheck.started(user.id(), agent.id(), conversationId, trigger, writesAllowed, clock.instant());
        if (trigger.choosesDelegates()) {
            check.recordBriefingDelegates(delegates.stream().map(Delegate::id).toList());
        }
        return check;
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


    /**
     * turn 을 돌리고, 어떻게 끝나든 잠금을 풀기 전에 끝을 정리한다. 정리는 {@link #finish} 가 한다. 정리가 실패해도 잠금은 푼다.
     */
    private void runCheck(CurrentUser owner, Long conversationId, TurnHandle handle, ProactiveCheckRun run) {
        boolean returned = false;
        RuntimeException failure = null;
        try {
            chat.runProactiveCheck(owner, conversationId, handle, run, event -> hub.publish(conversationId, event));
            returned = true;
        } catch (RuntimeException ex) {
            failure = ex;
        } finally {
            try {
                finish(conversationId, handle, run, returned, failure);
            } finally {
                turns.close(handle);
                if (returned) {
                    // 잠금을 푼 뒤, 자리 정리 전에 적는다. 정리 뒤면 실행 사건의 detail 이 비워진다(check-result-message 설계 DECISION13)
                    recordQuietly(() -> resultMessages.write(run, conversationId), conversationId);
                }
                if (run.check().trigger() != CheckTrigger.BRIEFING) {
                    // 잠금을 푼 뒤에 본다. 승인을 기다리거나 결과를 전하는 turn 이 열렸으면 정리기가 나중에 지운다
                    spots.tryClose(conversationId);
                }
            }
        }
    }


    /**
     * 끝난 살펴보기를 문서의 「끝날 때」 순서로 정리한다. 잠금을 풀기 전에 부른다. 잠금을 풀면 닫기 리스너가 곧바로 다음 turn 을 정하므로,
     * 그 전에 위임 결과를 전했다고 적어 두어야 점검 대화에 자동 turn 이 열리지 않는다.
     *
     * <p>시간 상한 스레드를 끝내고, 돌아온 turn 이면 제안을 저장하고, 위임 수와 함께 줄을 적고, 그 트리의 위임 결과를 전했다고 적고,
     * 끝났다는 사건을 낸다. 각 단계가 실패해도 다음 단계로 넘어간다.
     *
     * <p>예외로 끝났어도 상한에 닿았거나 사용자의 중지가 확정됐으면 멈춘 것으로 적고 실패 알림 줄을 남기지 않는다. 실행 줄이 이미
     * {@code FAILED} 로 적혀 멈춤 알림 줄이 저장되지 않았으면 여기서 남긴다. 알림 줄은 한 살펴보기에 하나다.
     *
     * @param returned turn 이 예외 없이 돌아왔다
     * @param failure turn 이 던진 예외. 돌아왔거나 {@link Error} 로 끝났으면 null 이다
     */
    private void finish(
        Long conversationId, TurnHandle handle, ProactiveCheckRun run, boolean returned, RuntimeException failure) {
        recordQuietly(run::close, conversationId);
        Long rootId = run.rootExecutionId();
        int delegations = rootId == null ? 0 : countDelegations(rootId, conversationId);
        if (returned) {
            // 돌아왔으면 답 메시지는 저장됐다. 답을 저장하지 못한 turn 은 예외로 끝나 제안과 보고를 남기지 않는다.
            recordQuietly(run::saveSuggestions, conversationId);
            recordQuietly(() -> run.record(delegations), conversationId);
            if (run.check().trigger() == CheckTrigger.BRIEFING) {
                recordQuietly(() -> briefingFinish.answered(run.check(), run.noticeSummary()), conversationId);
            }
            if (run.event() != null) {
                recordQuietly(() -> events.publishEvent(new EventCheckEnded(
                    run.check().userId(), conversationId, run.event(), run.notifyCount(), clock.instant())), conversationId);
            }
        } else if (run.limitStopped() || turns.isStopConfirmed(handle)) {
            log.info("멈춘 살펴보기가 예외로 끝났다 conversationId={}", conversationId, failure);
            String stoppedNotice = run.stoppedNoticeSaved() ? null : run.stoppedNotice();
            if (stoppedNotice != null) {
                recordQuietly(() -> notices.post(conversationId, stoppedNotice), conversationId);
            }
            recordQuietly(() -> run.record(delegations), conversationId);
            recordQuietly(
                () -> notices.publicIdOf(conversationId)
                    .ifPresent(
                        publicId -> hub.publish(conversationId, ChatEvent.stopped(publicId, null, rootId))),
                conversationId);
        } else {
            String code = failure instanceof ApiException api ? api.code().name() : ErrorCode.INTERNAL_ERROR.name();
            log.warn("살펴보기가 실패했다 conversationId={} code={}", conversationId, code, failure);
            recordQuietly(() -> run.recordFailure(code, delegations), conversationId);
            // 기억 작업과 비서 제안은 사람이 부르지 않은 일이라 점검 대화에 실패 줄을 남기지 않는다. 실행기나 다음 준비 요청이 다시 연다
            if (!run.check().trigger().quiet()) {
                String failed = run.check().trigger() == CheckTrigger.BRIEFING ? BRIEFING_FAILED_NOTICE : FAILED_NOTICE;
                recordQuietly(() -> notices.post(conversationId, failed), conversationId);
            }
            String message = failure instanceof ApiException ? failure.getMessage() : "internal error";
            recordQuietly(() -> hub.publish(conversationId, ChatEvent.error(code, message)), conversationId);
        }
        recordQuietly(() -> feedback.ended(run.check()), conversationId);
        if (rootId != null) {
            recordQuietly(() -> events.publishEvent(new ProactiveCheckEnded(rootId)), conversationId);
        }
    }


    /** 그 트리에서 맡긴 위임 자식 수. 세지 못하면 0 으로 적는다. */
    private int countDelegations(Long rootId, Long conversationId) {
        try {
            return Math.toIntExact(executions.countByRootExecutionIdAndDelegationKeyIsNotNull(rootId));
        } catch (RuntimeException ex) {
            log.warn("살펴보기 트리의 위임 수를 세지 못했다 conversationId={} rootExecutionId={}", conversationId, rootId, ex);
            return 0;
        }
    }


    private void markFailed(ProactiveCheck check, String errorCode) {
        try {
            check.fail(errorCode, 0, 0, clock.instant());
            checks.save(check);
        } catch (RuntimeException ex) {
            log.warn("시작하지 못한 살펴보기를 실패로 적지 못했다 checkId={}", check.id(), ex);
        }
    }


    /** 끝난 뒤의 기록이 실패해도 잠금 풀기와 다음 기록으로 넘어간다. */
    private static void recordQuietly(Runnable work, Long conversationId) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            log.warn("살펴보기의 끝을 기록하지 못했다 conversationId={}", conversationId, ex);
        }
    }


    private ProactiveCheckRun.Deps deps() {
        return new ProactiveCheckRun.Deps(properties, checks, followUps, suggestions, reactions, wakeMemory, messages, rooms, executions,
            contextAssembler, assistantName, parser, renderer, reportFactory, reports, chat, clock, backgroundTasks, serviceTime, transactions, organizing,
            taskSuggests, profileSeeds, watchResults, webOutcomes, webServices);
    }
}
