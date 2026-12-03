package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.application.dto.ProactiveCheckEnded;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.CheckConversations;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.application.dto.OpenedCheck;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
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
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 먼저 살펴보기의 진입점이다(ADR-080). 진입 경로는 {@code docs/features/proactive/proactive/README.md} 의 「진입점」 이 갖는다.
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
    private final RoomConversations rooms;
    private final BriefingFinish briefingFinish;
    private final ProactiveCheckRepository checks;
    private final FollowUpService followUps;
    private final LiveProperties<ProactiveCheckProperties> properties;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub hub;
    private final ConversationNotices notices;
    private final RoomNotices roomNotices;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ContextAssembler contextAssembler;
    private final CheckResultParser parser;
    private final CheckAnswerRenderer renderer;
    private final CheckReportFactory reportFactory;
    private final ExecutionDeliveryWriter deliveryWriter;
    private final ApplicationEventPublisher events;
    private final CheckFeedback feedback;
    private final FollowUpSuggestions suggestions;
    private final ReactionLedger reactions;
    private final WakeMemoryRead wakeMemory;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final ServiceTimeProperties serviceTime;


    /**
     * 살펴보기를 할 수 있는지, 요청자의 점검 대화, 요청자의 마지막 살펴보기를 읽는다.
     *
     * <p>준비 판정이 Hermes 를 부른다. 실패하면 그 예외를 그대로 올린다. 같은 에이전트를 쓰는 다른 사용자의 점검 대화와
     * 살펴보기는 싣지 않는다.
     */
    public CheckStatusView status(CurrentUser user, String agentCode) {
        Agent agent = agents.requireStartable(user, agentCode);
        CheckReadiness checked = readiness.check(agent);
        return new CheckStatusView(
            checked,
            checkConversations
                .find(user.id(), agent.id())
                .map(Conversation::publicId)
                .orElse(null),
            checks.findFirstByUserIdAndAgentIdAndTriggerNotOrderByIdDesc(user.id(), agent.id(), CheckTrigger.KNOWLEDGE_SEED).orElse(null));
    }


    /**
     * 살펴보기를 시작하고 점검 대화의 공개 식별자를 돌려준다. 결과는 그 대화의 SSE 와 이력으로 간다.
     *
     * <p>잠금을 잡고 살펴보기 줄을 저장한 뒤 가상 스레드에서 turn 을 돌리고 곧바로 돌아온다. 막는 까닭, 사용자 자리, 대화 잠금의
     * 거절은 그 전에 예외로 나간다. 사용자 자리가 없어 거절하면 이번에 만든 점검 대화를 지운다.
     *
     * @throws ApiException {@code AGENT_NOT_FOUND}, {@code AGENT_DISABLED}, {@code PROACTIVE_CHECK_UNAVAILABLE},
     * {@code USER_BUSY}, {@code CONVERSATION_BUSY}
     */
    public UUID start(CurrentUser user, String agentCode, CheckTrigger trigger) {
        return start(user, agentCode, trigger, ignored -> {
        });
    }


    /** 예약 작업이 점검 줄을 자기 실행 기록에 잇는 전용 진입점이다. */
    public UUID startScheduled(CurrentUser user, String agentCode, Consumer<ProactiveCheck> beforeRun) {
        return start(user, agentCode, CheckTrigger.SCHEDULED, beforeRun);
    }


    /**
     * 예약 작업이 자기 {@code task_run}에 정확히 그 점검 줄을 잇도록, Hermes 호출 전에 저장한 점검 줄을 넘긴다.
     * 기존 UUID 반환 경로는 위의 메서드가 유지한다.
     */
    public UUID start(CurrentUser user, String agentCode, CheckTrigger trigger, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, agentCode);
        requireReady(readiness.check(agent));
        return open(user, agent, trigger, beforeRun, null, List.of(), BriefingContext.EMPTY);
    }


    /**
     * 사건 감지가 새 항목으로 살펴보기를 연다(ADR-20261105 / event-watch). 계기는 {@code EVENT} 이고 에이전트의 쓰기 허용과 상관없이 읽기
     * 경계로 돈다. 점검 대화가 없으면 만든다. 바쁘면 {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다.
     *
     * @param beforeRun 살펴보기 줄과 같은 트랜잭션에서 부른다. 확인 지점을 이 안에서 옮겨 둘이 어긋나지 않게 한다
     */
    public UUID startEvent(
        CurrentUser user, String agentCode, EventBatch batch, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, agentCode);
        requireReady(readiness.checkEvent());
        return open(user, agent, CheckTrigger.EVENT, beforeRun, batch, List.of(), BriefingContext.EMPTY);
    }


    /**
     * 아침 브리핑을 기본 대화에서 연다(ADR-20261130 / morning-briefing). 계기는 {@code BRIEFING} 이고 쓰기 허용 경계로 돌아 플러그인 쓰기는
     * 승인 카드가 된다. 위험한 도구는 도구 판정이 막는다. 읽지 않은 보고로 건너뛰지 않는다. 기본 대화가 없으면 만든다. 바쁘면
     * {@code USER_BUSY} 나 {@code CONVERSATION_BUSY} 로 거절한다.
     *
     * @param primaryCode 기본 비서의 code
     * @param delegates 맡길 수 있는 전문 에이전트의 번호와 code. 판정 plugin 을 확인한 것이다
     */
    public UUID startBriefing(
        CurrentUser user, String primaryCode, List<Delegate> delegates, BriefingContext briefing, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        return open(user, agent, CheckTrigger.BRIEFING, beforeRun, null, delegates, briefing);
    }


    /**
     * 개인 지식 처음 채우기를 그 사용자의 점검 대화에서 연다(ADR-20261203 / personal-knowledge). 계기는 {@code KNOWLEDGE_SEED} 이고 에이전트의 쓰기
     * 허용과 상관없이 읽기 경계로 돈다. 답과 보고, 무소식 줄, 실패 알림 줄을 남기지 않는다. 바쁘면 {@code USER_BUSY} 나 {@code CONVERSATION_BUSY}
     * 로 거절한다.
     *
     * @param primaryCode 기본 비서의 code
     * @param beforeRun 살펴보기 줄과 같은 트랜잭션에서 부른다. 처음 채우기 줄을 이 안에서 도는 줄로 바꿔 둘이 어긋나지 않게 한다
     */
    public UUID startKnowledgeSeed(CurrentUser user, String primaryCode, Consumer<ProactiveCheck> beforeRun) {
        Agent agent = agents.requireStartable(user, primaryCode);
        requireReady(readiness.checkEvent());
        return open(user, agent, CheckTrigger.KNOWLEDGE_SEED, beforeRun, null, List.of(), BriefingContext.EMPTY);
    }


    /** 줄 도구를 부르기 전에 대화와 사용자 자리만 확인한다. 실제 시작에서 다시 확인한다. */
    public boolean briefingRoomAvailable(CurrentUser user) {
        Long roomId = rooms.find(user.id()).map(Conversation::id).orElse(null);
        return turns.canOpenBackground(user.id(), roomId);
    }


    private UUID open(
        CurrentUser user,
        Agent agent,
        CheckTrigger trigger,
        Consumer<ProactiveCheck> beforeRun,
        EventBatch event,
        List<Delegate> delegates,
        BriefingContext briefing) {
        OpenedCheck opened = trigger == CheckTrigger.BRIEFING
            ? new OpenedCheck(rooms.findOrCreate(user), false)
            : checkConversations.findOrCreate(user, agent);
        Conversation conversation = opened.conversation();
        if (trigger == CheckTrigger.SCHEDULED && hasUnreadReport(conversation.id())) {
            ProactiveCheck skipped = ProactiveCheck.started(
                user.id(),
                agent.id(),
                conversation.id(),
                trigger,
                agent.proactiveCheckWritesAllowed(),
                clock.instant());
            skipped.skip(CheckSkippedReason.UNREAD_REPORT, clock.instant());
            saveLinked(skipped, beforeRun);
            return conversation.publicId();
        }
        TurnHandle handle;
        try {
            handle = trigger.unattended()
                ? turns.openBackground(user.id(), conversation.id())
                : turns.open(user.id(), conversation.id());
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY && opened.created()) {
                checkConversations.deleteCreated(conversation.id());
            }
            throw ex;
        }
        ProactiveCheck check = null;
        try {
            check = saveLinked(startedCheck(user, agent, conversation.id(), trigger, delegates), beforeRun);
            // 기본 대화의 session 은 사람의 turn 과 함께 쓰므로 살펴보기 수로 바꾸지 않는다. 하루 단위 요약이 바꾼다.
            boolean renew = trigger != CheckTrigger.BRIEFING && renewsSession(conversation);
            ProactiveCheckRun run = new ProactiveCheckRun(user, agent.id(), check, renew, event, delegates.stream().map(Delegate::code).toList(), briefing, deps());
            backgroundTasks.start(
                "proactive-check-" + conversation.id(), () -> runCheck(user, conversation.id(), handle, run));
        } catch (RuntimeException | Error ex) {
            boolean cancelled = ex instanceof ApiException api && api.code() == ErrorCode.EVENT_WATCH_DISABLED;
            if (cancelled) {
                log.info("사건 감지가 꺼져 살펴보기 예약을 취소했다 conversationId={}", conversation.id());
                if (opened.created()) {
                    checkConversations.deleteCreated(conversation.id());
                }
            } else {
                log.warn("살펴보기를 시작하지 못했다 conversationId={}", conversation.id(), ex);
            }
            if (check != null) {
                markFailed(check, ErrorCode.INTERNAL_ERROR.name());
            }
            turns.close(handle);
            throw ex;
        }
        return conversation.publicId();
    }


    private ProactiveCheck startedCheck(CurrentUser user, Agent agent, Long conversationId, CheckTrigger trigger,
        List<Delegate> delegates) {
        // 시작할 때 옮긴 값이 실행의 경계를 정한다. 사건 감지와 처음 채우기는 항상 읽기로 돌고 브리핑의 쓰기는 승인 카드로 간다.
        boolean writesAllowed = trigger == CheckTrigger.BRIEFING
            || trigger != CheckTrigger.EVENT && trigger != CheckTrigger.KNOWLEDGE_SEED && agent.proactiveCheckWritesAllowed();
        ProactiveCheck check = ProactiveCheck.started(user.id(), agent.id(), conversationId, trigger, writesAllowed, clock.instant());
        if (trigger == CheckTrigger.BRIEFING) {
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


    /** 보고를 연 사용자만 시각을 적는다. 이미 연 보고를 다시 열어도 첫 시각을 보존한다. */
    @Transactional
    public void openReport(CurrentUser user, Long checkId) {
        ProactiveCheck check = checks.findByIdAndUserIdAndReportIsNotNull(checkId, user.id())
            .orElseThrow(
                () -> new ApiException(ErrorCode.PROACTIVE_CHECK_NOT_FOUND, "no such proactive check report"));
        check.openReport(clock.instant());
    }


    private boolean hasUnreadReport(Long conversationId) {
        return checks.existsByConversationIdAndReportIsNotNullAndReportOpenedAtIsNullAndTriggerNot(
            conversationId, CheckTrigger.EVENT);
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
            }
        }
    }


    /** 옮긴 줄의 첫 줄이다. 계기마다 「「메일 담당」 이 새 메일을 살펴봤어요」 처럼 누가 무엇을 했는지 쓴다. */
    private String transferLine(ProactiveCheckRun run) {
        String name = "「" + agents.findById(run.check().agentId()).map(agent -> agent.name()).orElse("비서") + "」";
        return switch (run.check().trigger()) {
            case EVENT -> name + " 이 새 " + CheckTransferLines.withObject(run.event() == null ? null : run.event().noun()) + " 살펴봤어요";
            case SCHEDULED -> name + " 의 매일 살펴보기예요";
            case MANUAL -> name + " 의 살펴보기 결과예요";
            // 브리핑은 기본 대화에서 돌아 옮긴 줄이 없다. 답을 옮기지 않으므로 여기 오지 않는다
            case BRIEFING -> name + " 의 아침 브리핑이에요";
            // 처음 채우기는 답을 남기지 않아 여기 오지 않는다
            case KNOWLEDGE_SEED -> name + " 이 개인 지식을 살펴봤어요";
        };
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
                recordQuietly(() -> briefingFinish.answered(run.check()), conversationId);
            }
            // 남긴 답을 기본 대화에도 옮긴 줄로 적는다. 점검 대화의 답과 보고는 그대로다(ADR-20261130 / room-results)
            run.answered().ifPresent(answer -> recordQuietly(
                () -> roomNotices.transfer(run.check().userId(), transferLine(run), answer), conversationId));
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
            // 처음 채우기는 사람이 부르지 않은 일이라 점검 대화에 실패 줄을 남기지 않는다. 처음 채우기 작업이 다시 시도한다
            if (run.check().trigger() != CheckTrigger.KNOWLEDGE_SEED) {
                String failed = run.check().trigger() == CheckTrigger.BRIEFING ? BRIEFING_FAILED_NOTICE : FAILED_NOTICE;
                recordQuietly(() -> notices.post(conversationId, failed), conversationId);
            }
            String message = failure instanceof ApiException ? failure.getMessage() : "internal error";
            recordQuietly(() -> hub.publish(conversationId, ChatEvent.error(code, message)), conversationId);
        }
        recordQuietly(() -> feedback.ended(run.check()), conversationId);
        if (rootId != null) {
            recordQuietly(() -> deliveryWriter.markTreeDelivered(rootId, clock.instant()), conversationId);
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
        return new ProactiveCheckRun.Deps(
            properties,
            checks,
            followUps,
            suggestions,
            reactions,
            wakeMemory,
            messages,
            executions,
            contextAssembler,
            parser,
            renderer,
            reportFactory,
            chat,
            clock,
            backgroundTasks,
            serviceTime);
    }
}
