package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.nextturn.application.dto.CheckSpotAnswer;
import com.bifos.assistant.chat.nextturn.application.dto.WakeRetryDue;
import com.bifos.assistant.chat.nextturn.application.port.CheckSpotAnswers;
import com.bifos.assistant.chat.nextturn.config.DelegationWakeProperties;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.chat.delivery.domain.ResultAlreadyDeliveredException;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

/**
 * 맡긴 일의 결과가 끝나면 부모 대화의 turn 을 자동으로 연다(ADR-040).
 *
 * <p>승인한 동작의 결과처럼 {@link AutoTurnResultSource} 가 낸 결과도 같은 turn 에 모아 전한다(ADR-050).
 *
 * <p>여는지는 그 대화의 turn 잠금을 잡을 수 있는지로 정한다. 잡지 못하면 그 turn 이 닫힐 때 {@link NextTurnDispatcher} 가 다시 부른다. 기다리는
 * 목록은 따로 두지 않는다. 아직 전하지 않은 끝난 위임 실행 줄이 곧 목록이다.
 *
 * <p>사용자 실행 한도에 닿으면 재시도를 건다(ADR-069). 결과를 잃지 않게 {@link #FAILURE_BACKOFF} 뒤 다시
 * 시도하되, 연속 {@link #MAX_BUSY_RETRIES} 번을 넘기면 {@link #LONG_BUSY_RETRY} 간격으로 늦춘다. 한 대화에 걸린 예약은
 * 하나뿐이라 짧은 간격으로 끝없이 되풀이하지 않는다. 재시도는 {@link WakeRetryDue} 사건으로 내고 {@link NextTurnDispatcher} 가 받는다. 대화를 다시 부르는
 * 자리를 그것 하나로 두기 위해서다.
 *
 * <p>잠금과 재시도 수는 {@link TurnCancellation} 의 메모리 맵처럼 서버 하나를 전제로 한다.
 */
@Service
@Slf4j
public class DelegationWakeService {

    /** 깨우기가 꺼져 자동 turn 을 열지 못한 결과의 실패 코드다. */
    static final String AUTO_TURN_DISABLED = "AUTO_TURN_DISABLED";

    /** 자동 turn 상한에 닿아 열지 못한 결과의 실패 코드다. */
    static final String AUTO_TURN_LIMIT = "AUTO_TURN_LIMIT";

    /** 자동 turn 한도에 닿았을 때 대화에 남기는 알림 줄이다. 같은 줄이 연달아 쌓이지 않게 글로 견준다. */
    static final String LIMIT_NOTICE = "자동으로 이어 가는 횟수를 넘었어요. 이어서 하려면 메시지를 보내 주세요";

    /**
     * 결과를 전하기 전에 실패한 자동 turn 뒤에 다시 열지 않고 기다리는 시간이다.
     *
     * <p>결과가 그대로 남으므로, 기다리지 않으면 그 turn 을 닫는 자리에서 같은 결과로 곧바로 다시 열어 같은 실패를 쉬지 않고
     * 되풀이한다. 이 시간이 지난 뒤의 사건, turn 닫기, 기동 훑기가 다시 시도한다.
     */
    static final Duration FAILURE_BACKOFF = Duration.ofSeconds(30);

    /** 사용자 실행 한도로 거절된 자동 turn 을 연달아 다시 시도하는 횟수의 상한이다. */
    static final int MAX_BUSY_RETRIES = 10;

    /** 연속 거절이 {@link #MAX_BUSY_RETRIES} 를 넘은 뒤의 재시도 간격이다. 결과가 끝내 남지 않게 늦게라도 다시 시도한다. */
    static final Duration LONG_BUSY_RETRY = Duration.ofMinutes(5);

    /** 재시도를 {@link #FAILURE_BACKOFF} 에서 이만큼 더 늦춘다. 실패 시각이 지워지기 전에 사건이 닿지 않게 한다. */
    private static final Duration BUSY_RETRY_MARGIN = Duration.ofSeconds(1);

    private final LiveProperties<DelegationWakeProperties> properties;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub hub;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final AgentService agents;
    private final AppUserRepository users;
    private final List<AutoTurnResultSource> sources;
    private final TaskScheduler scheduler;
    private final ApplicationEventPublisher events;
    private final BackgroundTasks backgroundTasks;
    private final RoomNotices roomNotices;
    private final CheckSpotAnswers checkSpotAnswers;
    private final Clock clock = Clock.systemUTC();
    /** 결과를 전하기 전에 자동 turn 이 실패한 대화와 그 시각이다. */
    private final Map<Long, Instant> lastFailures = new ConcurrentHashMap<>();
    /** 사용자 실행 한도로 자동 turn 이 연달아 거절된 대화와 그 횟수다. 잠금을 잡으면 지운다. */
    private final Map<Long, Integer> busyRetries = new ConcurrentHashMap<>();
    /** 사용자 실행 한도로 미룬 재시도가 걸려 있는 대화다. 한 대화에 예약을 하나만 둔다. */
    private final Set<Long> pendingBusyRetries = ConcurrentHashMap.newKeySet();


    public DelegationWakeService(
        LiveProperties<DelegationWakeProperties> properties,
        TurnCancellation turns,
        ChatService chat,
        ConversationEventHub hub,
        AgentExecutionRepository executions,
        ConversationRepository conversations,
        ChatMessageRepository messages,
        AgentService agents,
        AppUserRepository users,
        List<AutoTurnResultSource> sources,
        TaskScheduler scheduler,
        ApplicationEventPublisher events,
        BackgroundTasks backgroundTasks,
        RoomNotices roomNotices,
        CheckSpotAnswers checkSpotAnswers) {
        this.properties = properties;
        this.turns = turns;
        this.chat = chat;
        this.hub = hub;
        this.executions = executions;
        this.conversations = conversations;
        this.messages = messages;
        this.agents = agents;
        this.users = users;
        this.sources = List.copyOf(sources);
        this.scheduler = scheduler;
        this.events = events;
        this.backgroundTasks = backgroundTasks;
        this.roomNotices = roomNotices;
        this.checkSpotAnswers = checkSpotAnswers;
    }


    /** 기동 전에 끝났지만 전하지 못한 결과가 있는 대화를 돌려준다. 이 기능이 꺼져 있으면 비어 있다. */
    public List<Long> conversationsToWake() {
        if (!properties.current().enabled()) {
            return List.of();
        }
        Set<Long> found = new LinkedHashSet<>(executions.findConversationsWithUndeliveredResults());
        // 기동 정리가 결과를 모르는 것으로 바꾼 승인 줄도 여기서 전해진다.
        sources.forEach(source -> found.addAll(source.conversationsWithUndelivered()));
        return List.copyOf(found);
    }


    /**
     * 곧 자동 turn 으로 전할 결과가 있는 대화 수다. 배포의 끊길 일로 센다(무중단 배포 설계 「끊길 일」).
     *
     * <p>{@link #tryWake} 가 잠금을 잡기 전에 거르는 대화(지운 대화, 꺼진 에이전트, 주인 없음, 자동 turn 상한, 실패 뒤 기다림)는 세지 않는다.
     * 그 결과는 저장된 채 남아 재시작에 끊기지 않고, 세면 배포가 늘 접힌다.
     */
    public int deliverableCount() {
        DelegationWakeProperties settings = properties.current();
        int count = 0;
        for (Long conversationId : conversationsToWake()) {
            if (inFailureBackoff(conversationId)) {
                continue;
            }
            Optional<Conversation> found = conversations.findById(conversationId)
                .filter(conversation -> conversation.deletedAt() == null)
                .filter(conversation -> conversation.autoTurnCount() < settings.maxAutoTurns())
                .filter(conversation -> users.existsById(conversation.userId()));
            if (found.isPresent()
                && agents.findById(found.get().agentId()).filter(agent -> !agent.isDeleted() && agent.enabled()).isPresent()) {
                count++;
            }
        }
        return count;
    }


    /**
     * 그 대화에 전할 결과가 있고 turn 이 돌지 않으면 자동 turn 을 새 가상 스레드에서 연다.
     *
     * <p>꺼지거나 지운 에이전트, 지운 대화는 잠금을 잡기 전에 거른다. 잡은 뒤 아무것도 남기지 않고 닫으면
     * 닫기 리스너가 곧바로 다시 불러 끝없이 돈다. 거른 결과는 실행 줄에 그대로 남는다.
     */
    public void tryWake(Long conversationId) {
        DelegationWakeProperties settings = properties.current();
        if (!settings.enabled()) {
            abandonSeparate(conversationId, AUTO_TURN_DISABLED);
            return;
        }
        if (undeliveredItems(conversationId).isEmpty()) {
            return;
        }
        if (inFailureBackoff(conversationId)) {
            return;
        }
        Optional<Conversation> found = conversations.findById(conversationId);
        if (found.isEmpty() || found.get().deletedAt() != null) {
            return;
        }
        Conversation conversation = found.get();
        Optional<Agent> agent = agents.findById(conversation.agentId());
        if (agent.isEmpty() || agent.get().isDeleted()) {
            abandonSeparate(conversationId, ErrorCode.AGENT_NOT_FOUND.name());
            return;
        }
        if (!agent.get().enabled()) {
            abandonSeparate(conversationId, ErrorCode.AGENT_DISABLED.name());
            return;
        }
        Optional<AppUser> user = users.findById(conversation.userId());
        if (user.isEmpty()) {
            log.warn("대화 주인이 없어 맡긴 일의 결과를 전하지 않는다 conversationId={}", conversationId);
            return;
        }
        if (conversation.autoTurnCount() >= settings.maxAutoTurns()) {
            noticeLimitReached(conversation);
            abandonSeparate(conversationId, AUTO_TURN_LIMIT);
            return;
        }
        AppUser owner = user.get();
        TurnHandle handle;
        try {
            handle = turns.open(owner.id(), conversationId);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONVERSATION_BUSY) {
                // 도는 turn 이 닫힐 때 다시 확인한다.
                return;
            }
            if (ex.code() == ErrorCode.USER_BUSY) {
                // 결과는 전했다고 적지 않은 채 남는다. 사용자의 다른 대화가 끝나도 이 대화는 다시 불리지 않으므로 직접 예약한다.
                retryLaterAfterUserBusy(conversationId);
                return;
            }
            throw ex;
        }
        busyRetries.remove(conversationId);
        CurrentUser current = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        try {
            backgroundTasks.start(
                "delegation-wake-" + conversationId, () -> runAutoTurn(current, conversationId, handle));
        } catch (RuntimeException | Error ex) {
            log.warn("자동 turn 스레드를 띄우지 못했다 conversationId={}", conversationId, ex);
            turns.close(handle);
        }
    }


    /**
     * 자동 turn 을 열 수 없는 까닭을 확인한 자리에서 따로 전하는 출처(일의 결과 답)의 결과를 기다리게 두지 않고 실행 없는 실패 묶음으로 남긴다
     * (docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」). 사용자가 다시 전달로 받는다. 한 출처가 실패해도 다른 출처는 본다.
     */
    private void abandonSeparate(Long conversationId, String errorCode) {
        for (AutoTurnResultSource source : sources) {
            if (!source.separate()) {
                continue;
            }
            try {
                source.abandon(conversationId, errorCode);
            } catch (RuntimeException ex) {
                log.warn("열 수 없는 자동 turn 의 결과를 실패 묶음으로 남기지 못했다 conversationId={} source={}", conversationId, source.source(), ex);
            }
        }
    }


    /**
     * 자동 turn 을 돌리고 잠금을 푼다. 푸는 자리에서 닫기 리스너가 그 사이 쌓인 결과를 이어서 연다.
     *
     * <p>결과를 전했다고 적기 전에 실패하면 잠금을 풀기 전에 실패 시각을 적는다. 그래야 닫기 리스너가 같은 결과로 곧바로
     * 다시 열지 않는다.
     */
    private void runAutoTurn(CurrentUser owner, Long conversationId, TurnHandle handle) {
        Set<DeliveryItemRef> pending = Set.of();
        Set<DeliveryItemRef> deferred = new LinkedHashSet<>();
        try {
            pending = undeliveredItems(conversationId);
            Optional<ChatTurn> turn = chat.runDelegationResults(
                owner, conversationId, handle, event -> hub.publish(conversationId, event), deferred::addAll);
            lastFailures.remove(conversationId);
            turn.ifPresent(done -> transferToRoom(owner, conversationId, done));
        } catch (ResultAlreadyDeliveredException ex) {
            // 다른 쪽이 먼저 전한 예상된 경합이다. 쓰기는 모두 되돌아갔고 아직 낸 사건이 없어 오류 사건을 내지 않는다.
            log.warn("자동 turn 을 열기 전에 다른 쪽이 결과를 먼저 전했다 conversationId={} {}", conversationId, ex.getMessage());
            rememberFailureIfUndelivered(conversationId, pending, deferred);
        } catch (ApiException ex) {
            log.warn("자동 turn 이 실패했다 conversationId={} code={}", conversationId, ex.code(), ex);
            rememberFailureIfUndelivered(conversationId, pending, deferred);
            hub.publish(conversationId, ChatEvent.error(ex.code().name(), ex.getMessage()));
        } catch (RuntimeException ex) {
            log.error("자동 turn 이 예외로 끝났다 conversationId={}", conversationId, ex);
            rememberFailureIfUndelivered(conversationId, pending, deferred);
            hub.publish(conversationId, ChatEvent.error("INTERNAL_ERROR", "internal error"));
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 기본 대화가 아닌 대화의 자동 turn 답을 기본 대화에 다시 적는다(ADR-20261130 / room-results). 멈췄거나 답이 없으면 적지 않는다. 쓰다
     * 실패해도 답은 그 대화에 남는다.
     *
     * <p>점검 자리({@code CHECK_RUN})의 답은 {@link CheckSpotAnswers} 가 만든 결과 메시지로 적고, 남길 것이 없다고 하면 적지 않는다
     * (check-result-message 설계 「승인 뒤 이어진 답(PR2)」). 결과 메시지를 만들거나 쓰다 실패하면 로그만 남긴다. 검사하지 않은 블록이 섞인
     * 답을 옮긴 줄로 내보내지 않는다. 보관함 대화의 답은 옮긴 줄이다.
     */
    private void transferToRoom(CurrentUser owner, Long conversationId, ChatTurn turn) {
        if (turn.cancelled() || turn.assistantText() == null || turn.assistantText().isBlank()) {
            return;
        }
        conversations.findById(conversationId)
            .filter(conversation -> conversation.purpose() != ConversationPurpose.ROOM)
            .ifPresent(conversation -> {
                if (conversation.purpose() == ConversationPurpose.CHECK_RUN) {
                    checkSpotResult(owner, conversation, turn);
                    return;
                }
                transferLine(owner, conversation, turn);
            });
    }


    private void checkSpotResult(CurrentUser owner, Conversation spot, ChatTurn turn) {
        Optional<RoomResult> result;
        try {
            result = checkSpotAnswers.resultOf(
                new CheckSpotAnswer(owner.id(), spot.id(), spot.agentId(), turn.executionId(), turn.assistantText()));
        } catch (RuntimeException ex) {
            log.warn("점검 자리의 답을 결과 메시지로 만들지 못했다 conversationId={} error={}", spot.id(), ex.getClass().getSimpleName());
            return;
        }
        result.ifPresent(message -> roomNotices.result(owner.id(), message));
    }


    private void transferLine(CurrentUser owner, Conversation conversation, ChatTurn turn) {
        roomNotices.transfer(
            owner.id(),
            "「" + (conversation.title() == null || conversation.title().isBlank() ? "지난 대화" : conversation.title()) + "」 에 결과가 왔어요",
            turn.assistantText());
    }


    /**
     * 사용자 실행 한도로 거절된 대화의 재시도를 예약한다.
     *
     * <p>실패 시각을 적어 그 사이 다른 계기가 곧바로 다시 열지 않게 한다. 연속 거절이 {@link #MAX_BUSY_RETRIES} 번까지는
     * {@link #FAILURE_BACKOFF} 뒤에, 그 뒤로는 {@link #LONG_BUSY_RETRY} 뒤에 다시 시도한다. 이미 예약이 걸려 있으면 더 걸지
     * 않는다. 예약하지 못해도 예외를 올리지 않는다. 기존 계기가 다시 시도한다.
     */
    private void retryLaterAfterUserBusy(Long conversationId) {
        Instant now = Instant.now(clock);
        lastFailures.put(conversationId, now);
        int retries = busyRetries.merge(conversationId, 1, Integer::sum);
        if (!pendingBusyRetries.add(conversationId)) {
            return;
        }
        Duration delay = retries > MAX_BUSY_RETRIES ? LONG_BUSY_RETRY : FAILURE_BACKOFF.plus(BUSY_RETRY_MARGIN);
        if (retries == MAX_BUSY_RETRIES + 1) {
            log.info(
                "사용자 실행 한도로 자동 turn 이 연달아 거절돼 간격을 늘린다 conversationId={} retries={} delay={}",
                conversationId,
                retries,
                delay);
        }
        try {
            scheduler.schedule(() -> dueAfterUserBusy(conversationId, now), now.plus(delay));
        } catch (RuntimeException ex) {
            pendingBusyRetries.remove(conversationId);
            log.warn("사용자 실행 한도로 미룬 자동 turn 을 예약하지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 예약한 재시도의 때가 됐다. 새 가상 스레드에서 실패 시각을 지우고 사건을 낸다.
     *
     * <p>사건을 받는 쪽이 같은 스레드에서 DB 를 읽고 turn 을 연다. 스케줄러 스레드에서 그대로 돌리면 그동안 다른 예약
     * 작업이 밀린다.
     *
     * @param scheduledAt 예약하며 적은 실패 시각
     */
    private void dueAfterUserBusy(Long conversationId, Instant scheduledAt) {
        try {
            backgroundTasks.start(
                "delegation-wake-retry-" + conversationId, () -> retryAfterUserBusy(conversationId, scheduledAt));
        } catch (RuntimeException | Error ex) {
            pendingBusyRetries.remove(conversationId);
            log.warn("사용자 실행 한도로 미룬 자동 turn 의 재시도 스레드를 띄우지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 예약하며 적은 실패 시각을 지운 뒤 사건을 낸다.
     *
     * <p>지우지 않으면 {@link #inFailureBackoff} 가 실제 시계로 다시 세어 재시도가 막힐 수 있다. 그 사이 다른 실패가 새
     * 시각을 적었으면 지우지 않는다. 그 실패의 유예를 지킨다.
     */
    private void retryAfterUserBusy(Long conversationId, Instant scheduledAt) {
        pendingBusyRetries.remove(conversationId);
        lastFailures.remove(conversationId, scheduledAt);
        try {
            events.publishEvent(new WakeRetryDue(conversationId));
        } catch (RuntimeException ex) {
            log.warn("사용자 실행 한도로 미룬 자동 turn 을 다시 시도하지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /**
     * 이 turn 이 열릴 때 있던 결과가 아직 남아 있으면 실패 시각을 적는다. 전한 뒤의 실패는 같은 결과로 다시 열지 않으므로 적지 않는다.
     *
     * <p>일부러 다음 turn 으로 미룬 결과({@code deferred})만 남았으면 적지 않아 이 turn 이 닫힐 때 바로 이어 전한다. 따로 전하는 일의 결과처럼 순서를 기다리던
     * 결과가 남았으면 적는다. Hermes 가 죽은 동안 남은 결과가 쉬지 않고 차례로 실패하지 않게 한다. 미룬 결과를 전하는 turn 은 미룬 것이 없으므로, 그 turn 이 전하지
     * 못하고 실패하면 여기서 쉰다.
     */
    private void rememberFailureIfUndelivered(Long conversationId, Set<DeliveryItemRef> pending, Set<DeliveryItemRef> deferred) {
        try {
            boolean stillUndelivered = undeliveredItems(conversationId).stream()
                .anyMatch(item -> pending.contains(item) && !deferred.contains(item));
            if (stillUndelivered) {
                lastFailures.put(conversationId, Instant.now(clock));
            }
        } catch (RuntimeException ex) {
            // 남았는지 모르면 남은 것으로 본다. 쉬지 않고 다시 여는 것보다 잠시 늦게 전하는 편이 낫다.
            log.warn("자동 turn 이 전하려던 결과가 남았는지 읽지 못했다 conversationId={}", conversationId, ex);
            lastFailures.put(conversationId, Instant.now(clock));
        }
    }


    /** 그 대화에 아직 전하지 않은 결과들의 이름이다. 위임 결과와 다른 쪽이 낸 결과를 함께 본다. */
    private Set<DeliveryItemRef> undeliveredItems(Long conversationId) {
        Set<DeliveryItemRef> items = new LinkedHashSet<>();
        executions.findUndeliveredResults(conversationId)
            .forEach(result -> items.add(new DeliveryItemRef(ResultDeliveryRecorder.DELEGATION_SOURCE, String.valueOf(result.id()))));
        sources.forEach(source -> source.undeliveredKeys(conversationId)
            .forEach(key -> items.add(new DeliveryItemRef(source.source(), key))));
        return items;
    }


    private boolean inFailureBackoff(Long conversationId) {
        Instant failedAt = lastFailures.get(conversationId);
        if (failedAt == null) {
            return false;
        }
        if (failedAt.plus(FAILURE_BACKOFF).isAfter(Instant.now(clock))) {
            return true;
        }
        lastFailures.remove(conversationId, failedAt);
        return false;
    }


    /**
     * 한도에 닿았다는 알림 줄을 남긴다. 마지막 줄이 이미 그 알림이면 남기지 않는다.
     *
     * <p>잠금 없이 저장하므로 두 사건이 겹치면 두 줄이 생길 수 있다. 알림 한 줄이 더 남는 것뿐이라 잠그지 않는다.
     */
    private void noticeLimitReached(Conversation conversation) {
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        if (!history.isEmpty()) {
            ChatMessage last = history.getLast();
            if (last.role() == MessageRole.SYSTEM && LIMIT_NOTICE.equals(last.content())) {
                return;
            }
        }
        ChatMessage saved = messages.save(ChatMessage.fromSystem(conversation.id(), LIMIT_NOTICE, clock.instant()));
        hub.publish(conversation.id(), ChatEvent.system(conversation.publicId(), saved.id(), LIMIT_NOTICE));
    }
}
