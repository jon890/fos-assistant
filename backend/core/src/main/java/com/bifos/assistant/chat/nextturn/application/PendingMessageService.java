package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.reply.application.ReplyTargets;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import com.bifos.assistant.chat.conversation.domain.PlanChoice;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * turn 이 도는 동안 보낸 글을 대기 줄에 쌓고, 취소하고, 멈춘 줄을 푼다(ADR-048).
 *
 * <p>보내는 것은 {@link NextTurnDispatcher} 가 맡는다. 여기서는 줄을 바꾼 뒤 그 자리를 부르기만 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PendingMessageService {

    static final int MAX_ITEMS = 5;

    /** 합친 글이 사용자 메시지 하나로 저장되므로 메시지 길이 상한과 같다. */
    static final int MAX_MERGED_CHARS = 8000;

    private final ConversationAccess access;
    private final AgentService agents;
    private final PendingMessageStore pendingMessages;
    private final ConversationEventHub hub;
    private final NextTurnDispatcher dispatcher;
    private final SteerService steer;
    private final ReplyTargets replyTargets;
    private final ApplicationEventPublisher events;

    private final Clock clock = Clock.systemUTC();


    public PendingQueue queue(CurrentUser user, Long conversationId) {
        Conversation conversation = access.requireOwn(user, conversationId);
        return queueOf(conversation.id());
    }


    /**
     * 대기 메시지를 더한다. 도는 turn 이 없으면 곧바로 보낸다.
     *
     * <p>turn 이 도는지 먼저 보지 않고 언제나 저장한 뒤 다음 turn 을 정하는 자리를 부른다. 먼저 보고 정하면 보는
     * 순간과 저장하는 순간 사이에 turn 이 닫혔을 때 그 글을 보낼 계기가 없다.
     *
     * <p>상한 확인과 저장은 대화 줄을 잠근 한 트랜잭션이라, 같은 대화에 동시에 더해도 상한을 넘지 않는다. 멈춘 줄에 더한 글은
     * 멈춘 채로 들어간다.
     */
    public PendingQueue enqueue(CurrentUser user, Long conversationId, String text) {
        return enqueue(user, conversationId, text, false);
    }


    /**
     * 대기 메시지를 더하고, 입력창 글이면 도는 실행에 끼워 넣어 본다(ADR-20261116 / run-steer).
     *
     * <p>끼우기는 줄이 비어 있고 멈추지 않았을 때만 한다. 그렇지 않으면 나중 글이 먼저 들어가 순서가 뒤집힌다. 「끼우는 중」 표시는 글을
     * 더하는 같은 잠금 안에서 건다. 따로 걸면 그 사이 다른 turn 이 그 글을 꺼내 간다. 상한은 말풍선이 이미 있는 글을 세지 않는다.
     *
     * @param steerRequested 화면이 입력창에 쓴 글이라고 표시했다
     */
    public PendingQueue enqueue(CurrentUser user, Long conversationId, String text, boolean steerRequested) {
        return enqueue(user, conversationId, text, steerRequested, null);
    }


    /**
     * {@link #enqueue(CurrentUser, Long, String, boolean)} 와 같고, 글이 가리킨 메시지 번호를 함께 둔다(open-ask-cards 설계).
     *
     * <p>번호는 보통 답장과 같게 이 대화의 집을 수 있는 메시지인지 본다. 가리킨 글은 지난 선택 카드의 답이라 끼워 넣지 않는다.
     *
     * @param replyMessageId 가리킨 메시지 번호. 없으면 null
     * @throws ApiException 가리킨 메시지가 이 대화에 없으면 {@code MESSAGE_NOT_FOUND}
     */
    public PendingQueue enqueue(
        CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId) {
        return enqueue(user, conversationId, text, steerRequested, replyMessageId, List.of());
    }


    public PendingQueue enqueue(CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId,
        List<PlanChoice> planChoices) {
        return enqueue(user, conversationId, text, steerRequested, replyMessageId, null, planChoices);
    }


    /**
     * 아침 브리핑의 [이어 하기] 가 정해 둔 글을 대기 줄에 더한다(resume-yesterday 설계 「다시 시키기(PR2)」). 끼워 넣지 않고 가리킨 메시지도 없다.
     * 도는 turn 이 없으면 곧바로 보내고, 있으면 대기 말풍선으로 두었다가 그 답이 끝난 뒤 보낸다.
     *
     * @throws ApiException 줄이 가득 차면 {@code PENDING_QUEUE_FULL}
     */
    public PendingQueue enqueueResume(CurrentUser user, Long conversationId, String text, ResumeRef resume) {
        return enqueue(user, conversationId, text, false, null, resume, List.of());
    }


    private PendingQueue enqueue(
        CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId, ResumeRef resume,
        List<PlanChoice> planChoices) {
        Conversation conversation = access.requireOwn(user, conversationId);
        requireQueueable(conversation);
        if (replyMessageId != null) {
            replyTargets.resolve(conversation, new ReplyPick(replyMessageId, null, null));
        }
        boolean wantsSteer = replyMessageId == null && resume == null && (planChoices == null || planChoices.isEmpty())
            && steer.eligible(conversation, text, steerRequested);
        AtomicReference<Long> steeringId = new AtomicReference<>();
        PendingMessages changed = pendingMessages.change(conversation.id(), queue -> {
            if (queue.countable() >= MAX_ITEMS || queue.mergedLength(text) > MAX_MERGED_CHARS) {
                throw new ApiException(ErrorCode.PENDING_QUEUE_FULL, "the pending queue is full");
            }
            PendingMessages appended = queue.append(text, Instant.now(clock), replyMessageId, resume, planChoices);
            steeringId.set(null);
            if (wantsSteer && queue.isEmpty()) {
                Long added = appended.items().getLast().id();
                steeringId.set(added);
                return appended.withSteering(added, true);
            }
            return appended;
        });
        if (resume != null) {
            return afterResumeQueued(conversation, changed);
        }
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        if (steeringId.get() != null) {
            steer.steer(conversation, steeringId.get(), text, user.id());
        }
        dispatcher.tryNext(conversation.id());
        // 다시 읽은 줄에서는 그 글이 이미 다음 turn 으로 빠졌을 수 있다. 화면이 방금 보낸 글을 놓치지 않게 따로 담는다.
        return queueOf(conversation.id()).withAdded(changed.items().getLast());
    }


    /**
     * [이어 하기] 글을 넣은 뒤의 일이다. 글은 이미 줄에 들어갔으므로 여기서 실패해도 오류로 올리지 않는다. 올리면 부른 쪽이 넣기 전 실패로 보고 다시 누르게 해 같은 글이
     * 두 번 간다(resume-yesterday 설계 「다시 시키기(PR2)」 6번).
     */
    private PendingQueue afterResumeQueued(Conversation conversation, PendingMessages changed) {
        PendingMessage added = changed.items().getLast();
        try {
            hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
            dispatcher.tryNext(conversation.id());
            return queueOf(conversation.id()).withAdded(added);
        } catch (RuntimeException ex) {
            log.warn("이어 하기 글을 넣은 뒤 보내기를 시작하지 못했다 conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
            return PendingQueue.of(changed).withAdded(added);
        }
    }


    /**
     * 대기 메시지 하나를 취소한다. 이미 보내졌거나 없으면 {@code PENDING_MESSAGE_NOT_FOUND} 다.
     *
     * <p>[이어 하기] 로 넣은 글이면 줄을 바꾼 뒤 {@link PendingResumeCancelled} 를 낸다. 받는 쪽이 실패해도 취소는 그대로다.
     */
    public void cancel(CurrentUser user, Long conversationId, Long pendingId) {
        Conversation conversation = access.requireOwn(user, conversationId);
        AtomicReference<ResumeRef> cancelled = new AtomicReference<>();
        pendingMessages.change(conversation.id(), queue -> {
            cancelled.set(queue.find(pendingId).map(PendingMessage::resume).orElse(null));
            if (!queue.containsAll(List.of(pendingId))) {
                throw new ApiException(ErrorCode.PENDING_MESSAGE_NOT_FOUND, "no such pending message");
            }
            if (queue.find(pendingId).map(PendingMessage::steering).orElse(false)) {
                // 끼우기 답을 기다리는 글이다. 취소를 받으면 입력창으로 돌아간 글과 모델에 들어간 글이 함께 생긴다.
                throw new ApiException(ErrorCode.CONVERSATION_BUSY, "the message is being steered into the running turn");
            }
            return queue.without(List.of(pendingId));
        });
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        if (cancelled.get() != null) {
            try {
                events.publishEvent(new PendingResumeCancelled(conversation.id(), user.id(), cancelled.get()));
            } catch (RuntimeException ex) {
                log.warn("이어 하기 글을 취소한 사건을 전하지 못했다 conversationId={}", conversation.id(), ex);
            }
        }
    }


    /** 멈춰 둔 대기 줄을 풀어 보낸다. turn 이 돌고 있으면 그 turn 이 끝난 뒤 간다. */
    public PendingQueue release(CurrentUser user, Long conversationId) {
        Conversation conversation = access.requireOwn(user, conversationId);
        pendingMessages.hold(conversation.id(), false);
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        dispatcher.tryNext(conversation.id());
        return queueOf(conversation.id());
    }


    /** 보통 보내기와 같은 순서와 메시지로 거절한다. */
    private void requireQueueable(Conversation conversation) {
        Agent agent = agents.requireById(conversation.agentId());
        if (agent.isDeleted()) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
        }
        if (!agent.enabled()) {
            throw new ApiException(ErrorCode.AGENT_DISABLED, "this agent is disabled");
        }

    }


    private PendingQueue queueOf(Long conversationId) {
        return PendingQueue.of(pendingMessages.read(conversationId));
    }
}
