package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.reply.application.CardAnswerOrigins;
import com.bifos.assistant.chat.reply.application.dto.CardAnswer;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.chat.turn.application.port.PlanEditTargets;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.nextturn.application.dto.PendingAppend;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.reply.application.ReplyTargets;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.chat.turn.application.dto.JudgmentTarget;
import java.time.Clock;
import java.time.Instant;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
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
    private final MidTurnJudgeService judge;
    private final MidTurnSwitch midTurn;
    private final ReplyTargets replyTargets;
    private final CardAnswerOrigins cardAnswers;
    private final TurnCancellation turns;
    private final PlanEditTargets planEditTargets;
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
     * 대기 메시지를 더하고, 기능이 켜진 사용자의 답 중 입력창 글이면 의도를 판단한다(mid-turn-message 설계 「판단할 글」).
     *
     * <p>줄이 멈추지 않았으면 앞 대기 글이 있어도 판단한다. 앞 글을 고치는 말인지는 판단이 정한다(스펙 DECISION11). 판단 표시는 글을 더하는 같은 잠금 안에서
     * 붙인다. 상한은 말풍선이 이미 있는 글을 세지 않는다.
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
        return enqueue(user, conversationId, text, steerRequested, replyMessageId, PlanEdit.NONE);
    }


    public PendingQueue enqueue(CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId,
        PlanEdit planEdit) {
        return enqueue(user, conversationId, text, steerRequested, replyMessageId, null, planEdit);
    }


    /**
     * {@link #enqueue(CurrentUser, Long, String, boolean, Long, PlanEdit)} 와 같고, 글을 누가 만들었는지와 카드 글이 온 실행을 함께 둔다.
     *
     * @param askMessageId 질문 카드의 답이면 그 카드가 든 답의 번호. 아니면 null 이다. 열린 카드의 답이 맞을 때만 그 실행을 잇는 글로 적는다
     */
    public PendingQueue enqueue(CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId,
        PlanEdit planEdit, TextSource source, Long originExecutionId, Long askMessageId) {
        if (source == TextSource.PERSON) {
            Long id = access.requireOwn(user, conversationId).id();
            // 카드의 답은 입력창 글이 아니라 도는 답에 끼우지 않는다. 끼운 글은 카드를 답한 것으로 만들지 않아 같은 카드가 다시 통과한다
            return afterAppend(append(user, conversationId, text, steerRequested && askMessageId == null, replyMessageId, askMessageId, null, planEdit,
                TextSource.PERSON, null, false,
                queue -> Followed.of(cardAnswers.executionOf(id, askMessageId, replyMessageId, text, queue, runningCardAnswer(id)).orElse(null))));
        }
        // 화면이 보낸 실행 번호는 확인한 것이 아니라 잇는 실행으로 적지 않는다
        return enqueuePressed(user, conversationId, text, source, originExecutionId, false, Followed.NONE);
    }


    /** 지금 도는 turn 이 받은 카드 답이다. turn 이 이미 닫혔으면 답이 저장된 뒤라 메시지에서 보인다. 그래서 메시지보다 먼저 읽는다. */
    private CardAnswer runningCardAnswer(Long conversationId) {
        return turns.findByConversation(conversationId).map(TurnHandle::cardAnswer).orElse(null);
    }


    /**
     * 카드 단추가 만든 이어 가기 글을 더한다.
     *
     * @param originExecutionId 카드를 띄운 실행. 모르면 null
     * @param evaluation 카드를 띄운 실행이 품질 평가다. 이어 가는 turn 도 평가로 돈다
     */
    public PendingQueue enqueueCard(CurrentUser user, Long conversationId, String text, Long originExecutionId, boolean evaluation) {
        return enqueuePressed(user, conversationId, text, TextSource.CARD, originExecutionId, evaluation, Followed.of(originExecutionId));
    }


    /** 단추가 만든 글은 사람이 쓴 말이 아니라 끼워 넣거나 의도를 판단하지 않는다. */
    private PendingQueue enqueuePressed(CurrentUser user, Long conversationId, String text, TextSource source, Long originExecutionId, boolean evaluation,
        Followed followed) {
        return afterAppend(append(user, conversationId, text, false, null, null, PlanEdit.NONE, source, originExecutionId, evaluation, queue -> followed));
    }


    /** 품질 평가가 답 중에 보내는 글을 사람이 입력창에 쓴 글과 같은 길로 더한다. 다음 차례로 가도 평가로 남는다. */
    public PendingQueue enqueueEvaluation(CurrentUser user, Long conversationId, String text) {
        return afterAppend(append(user, conversationId, text, true, null, null, PlanEdit.NONE, TextSource.PERSON, null, true, queue -> Followed.NONE));
    }


    /**
     * 아침 브리핑의 [이어 하기] 가 정해 둔 글을 대기 줄에 더한다(resume-yesterday 설계 「다시 시키기(PR2)」). 끼워 넣지 않고 가리킨 메시지도 없다.
     * 도는 turn 이 없으면 곧바로 보내고, 있으면 대기 말풍선으로 두었다가 그 답이 끝난 뒤 보낸다.
     *
     * @throws ApiException 줄이 가득 차면 {@code PENDING_QUEUE_FULL}
     */
    public PendingQueue enqueueResume(CurrentUser user, Long conversationId, String text, ResumeRef resume) {
        return enqueue(user, conversationId, text, false, null, resume, PlanEdit.NONE);
    }


    private PendingQueue enqueue(
        CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId, ResumeRef resume,
        PlanEdit planEdit) {
        PendingAppend appended = append(user, conversationId, text, steerRequested, replyMessageId, resume, planEdit, TextSource.PERSON, null, false, queue -> Followed.NONE);
        return resume == null ? afterAppend(appended) : afterResumeAppended(appended);
    }


    /**
     * 글을 대기 줄에 더하기만 한다. 화면 알림과 판단 시작, 다음 turn 열기는 하지 않는다. 부르는 쪽 트랜잭션이 있으면 그 안에서 더하므로, 다른 줄과 함께 되돌릴 일이 그
     * 트랜잭션에서 이 메서드를 부르고 커밋한 뒤 {@link #afterAppend} 를 부른다(eval-screen-actions 설계 「다시 시도」 5번). 커밋 전에 turn 을 열면 되돌린 글을 그
     * turn 이 찾는다.
     *
     * @param replyMessageId 가리킨 메시지 번호. 없으면 null
     * @param source 글을 누가 만들었는가
     * @param originExecutionId 단추가 이어 가는 실행. 사용자가 쓴 글이거나 모르면 null
     * @param evaluation 품질 평가가 넣는 글이다
     * @throws ApiException 가리킨 메시지가 이 대화에 없으면 {@code MESSAGE_NOT_FOUND}, 줄이 가득 차면 {@code PENDING_QUEUE_FULL}
     */
    public PendingAppend append(CurrentUser user, Long conversationId, String text, Long replyMessageId, TextSource source,
        Long originExecutionId, boolean evaluation) {
        return append(user, conversationId, text, false, replyMessageId, null, PlanEdit.NONE, source, originExecutionId, evaluation, queue -> Followed.NONE);
    }


    /**
     * 사람이 넘기기 카드를 마친 뒤 서버가 이어 가는 글을 대기 줄에 더하기만 한다. 카드를 닫는 트랜잭션 안에서 부르고, 커밋한 뒤 {@link #afterAppend} 를 부른다. 넣지 못하면
     * 카드도 닫히지 않게 하려는 것이다.
     *
     * <p>개수와 길이 상한에 세지 않고, 멈춘 줄에서도 이 글만 먼저 나간다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류"). 아직 부르는 자리가 없다.
     *
     * @param originExecutionId 카드를 띄운 실행. 모르면 null
     * @param evaluation 카드를 띄운 실행이 품질 평가다
     */
    public PendingAppend appendFinish(CurrentUser user, Long conversationId, String text, Long originExecutionId, boolean evaluation) {
        return append(user, conversationId, text, false, null, null, PlanEdit.NONE, TextSource.CARD, originExecutionId, evaluation,
            queue -> Followed.addedByServer(originExecutionId));
    }


    /**
     * 단추가 보낸 글을 출처와 함께 대기 줄에 더하기만 한다. {@link #append(CurrentUser, Long, String, Long, TextSource, Long, boolean)} 처럼 부르는 쪽 트랜잭션 안에서 더하고, 커밋한 뒤
     * {@link #afterResumeAppended} 를 부른다. 할 일의 「지금 하기」 가 시작 표시와 글을 함께 남기거나 함께 되돌린다(card-statement 설계 「두 번 누르기 막기」).
     *
     * @throws ApiException 줄이 가득 차면 {@code PENDING_QUEUE_FULL}
     */
    public PendingAppend appendResume(CurrentUser user, Long conversationId, String text, ResumeRef resume) {
        return append(user, conversationId, text, false, null, resume, PlanEdit.NONE, TextSource.PERSON, null, false, queue -> Followed.NONE);
    }


    private PendingAppend append(
        CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId, ResumeRef resume,
        PlanEdit planEdit, TextSource source, Long originExecutionId, boolean evaluation, Function<PendingMessages, Followed> following) {
        return append(user, conversationId, text, steerRequested, replyMessageId, null, resume, planEdit, source, originExecutionId, evaluation, following);
    }


    /**
     * @param askMessageId 질문 카드의 답이면 그 카드가 든 답. 아니면 null 이다. 이어 하기로 확인한 답은 카드를 가리킨 글로 남긴다. 기다리는 동안 다른 글이 먼저 저장되면 카드가 열린 채 남아
     * 같은 카드의 답이 한 번 더 지나기 때문이다
     * @param following 잠근 대기 줄을 보고 이 글이 이미 시작한 일을 잇는지 정한다
     */
    private PendingAppend append(
        CurrentUser user, Long conversationId, String text, boolean steerRequested, Long replyMessageId, Long askMessageId, ResumeRef resume,
        PlanEdit planEdit, TextSource source, Long originExecutionId, boolean evaluation, Function<PendingMessages, Followed> following) {
        Conversation conversation = access.requireOwn(user, conversationId);
        requireQueueable(conversation);
        if (replyMessageId != null) {
            replyTargets.resolve(conversation, new ReplyPick(replyMessageId, null, null));
        }
        planEditTargets.requirePlan(user, conversation.id(), planEdit.workId());
        JudgmentTarget target = replyMessageId == null && resume == null && planEdit.isEmpty()
            ? steer.judgeRoot(conversation, text, steerRequested).orElse(null) : null;
        AtomicReference<Long> judgedId = new AtomicReference<>();
        boolean early = target != null && target.executionId() == null;
        try {
            PendingMessages changed = pendingMessages.change(conversation.id(), queue -> {
                Followed followed = following.apply(queue);
                if (!followed.serverAdded() && (queue.countable() >= MAX_ITEMS || queue.mergedLength(text) > MAX_MERGED_CHARS)) {
                    throw new ApiException(ErrorCode.PENDING_QUEUE_FULL, "the pending queue is full");
                }
                Long pointed = replyMessageId == null && followed.executionId() != null ? askMessageId : replyMessageId;
                PendingMessages appended = queue.append(text, Instant.now(clock), pointed, resume, planEdit, source, originExecutionId, evaluation, followed);
                judgedId.set(null);
                if (target != null && !queue.held()) {
                    // 판단 표시는 글을 더하는 같은 잠금 안에서 붙인다. 따로 붙이면 그 사이 다른 turn 이 그 글을 꺼내 간다(스펙 DECISION11)
                    Long added = appended.items().getLast().id();
                    judgedId.set(added);
                    return appended.withJudgment(added, PendingJudgment.JUDGING, target.executionId(), null, target.beforeRun());
                }
                return appended;
            });
            if (early && judgedId.get() != null) {
                judge.whenRootReady(conversation.id(), changed.items().getLast(), target);
                early = false;
            }
            return new PendingAppend(conversation, changed, judgedId.get() != null && target.executionId() != null);
        } finally {
            if (early) {
                target.judged().complete(null);
            }
        }
    }


    /** {@link #append} 로 더한 글을 화면에 알리고, 판단을 시작하고, 다음 turn 을 연다. 더한 트랜잭션이 커밋한 뒤에 부른다. */
    public PendingQueue afterAppend(PendingAppend appended) {
        Conversation conversation = appended.conversation();
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        if (appended.judged()) {
            // 판단은 요청 밖에서 돈다. 이 응답은 판단을 기다리지 않는다
            judge.start(conversation.id());
        }
        dispatcher.tryNext(conversation.id());
        // 다시 읽은 줄에서는 그 글이 이미 다음 turn 으로 빠졌을 수 있다. 화면이 방금 보낸 글을 놓치지 않게 따로 담는다.
        return queueOf(conversation.id()).withAdded(appended.added());
    }


    /**
     * {@link #appendResume} 로 넣은 글을 화면에 알리고 다음 turn 을 연다. 더한 트랜잭션이 커밋한 뒤에 부른다. 글은 이미 줄에 들어갔으므로 여기서 실패해도 오류로 올리지 않는다. 올리면 부른 쪽이 넣기 전 실패로 보고 다시 누르게 해 같은 글이
     * 두 번 간다(resume-yesterday 설계 「다시 시키기(PR2)」 6번).
     */
    public PendingQueue afterResumeAppended(PendingAppend appended) {
        Conversation conversation = appended.conversation();
        PendingMessage added = appended.added();
        try {
            hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
            dispatcher.tryNext(conversation.id());
            return queueOf(conversation.id()).withAdded(added);
        } catch (RuntimeException ex) {
            log.warn("이어 하기 글을 넣은 뒤 보내기를 시작하지 못했다 conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
            return PendingQueue.of(appended.queue()).withAdded(added);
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
            if (queue.find(pendingId).map(PendingMessage::holdsTurn).orElse(false)) {
                // 끼우기 답이나 판단, 멈춤을 기다리는 글이다. 취소를 받으면 입력창으로 돌아간 글과 모델에 들어간 글이 함께 생긴다(스펙 DECISION13).
                throw new ApiException(ErrorCode.CONVERSATION_BUSY, "the message is being judged or steered into the running turn");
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


    /**
     * 「지금 반영」. 「답이 끝나면 할게요」(나중에)로 둔 글 하나만 지금 도는 답에 넣는다(mid-turn-message 설계 「API 와 계약」, 스펙 DECISION20). 앞에 대기 중인
     * 다른 글은 그대로 다음 차례로 간다. 넣을 turn 이 없으면(답이 끝남) 바꾸지 않고 줄을 돌려준다. 결과는 pending, steer 사건으로 온다.
     *
     * @throws ApiException 그 글이 없으면 {@code PENDING_MESSAGE_NOT_FOUND}, 나중에가 아니거나 기능이 꺼졌으면 {@code VALIDATION_FAILED}, 다른 글이 판단이나
     * steer 응답을 기다리면 {@code CONVERSATION_BUSY}
     */
    public PendingQueue steerNow(CurrentUser user, Long conversationId, Long pendingId) {
        Conversation conversation = access.requireOwn(user, conversationId);
        if (!midTurn.enabledFor(conversation.userId())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "mid-turn steering is not enabled");
        }
        Long root = steer.runningRoot(conversation.id()).orElse(null);
        AtomicReference<PendingMessage> chosen = new AtomicReference<>();
        pendingMessages.change(conversation.id(), queue -> {
            PendingMessage item = queue.find(pendingId)
                .orElseThrow(() -> new ApiException(ErrorCode.PENDING_MESSAGE_NOT_FOUND, "no such pending message"));
            if (item.judgment() != PendingJudgment.LATER) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "only a message left for later can be steered now");
            }
            if (queue.blockedBySteering()) {
                throw new ApiException(ErrorCode.CONVERSATION_BUSY, "another message is being judged or steered");
            }
            if (root == null) {
                return queue;
            }
            chosen.set(item);
            return queue.steeringAgain(pendingId, root);
        });
        if (chosen.get() != null) {
            hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
            try {
                steer.steer(conversation, pendingId, chosen.get().content(), user.id(), root);
            } finally {
                // 끼우는 중 표시를 붙인 사이 답이 끝나면 닫힐 때의 다음 차례 열기가 그 표시에 막힌다. steer 가 거절돼 나중에로 돌아간 글이
                // 대기 줄에 남지 않게 여기서 다시 연다. 답이 아직 돌면 아무것도 하지 않는다
                dispatcher.tryNext(conversation.id());
            }
        }
        return queueOf(conversation.id());
    }


    /** 멈춰 둔 대기 줄을 풀어 보낸다. turn 이 돌고 있으면 그 turn 이 끝난 뒤 간다. */
    public PendingQueue release(CurrentUser user, Long conversationId) {
        Conversation conversation = access.requireOwn(user, conversationId);
        pendingMessages.hold(conversation.id(), false);
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        dispatcher.tryNext(conversation.id());
        return queueOf(conversation.id());
    }


    /** 대기 줄을 멈춘다. 자동으로 묻는 평가가 대화를 정리할 때 남은 글로 새 turn 이 열리지 않게 한다. */
    public void hold(CurrentUser user, Long conversationId) {
        pendingMessages.hold(access.requireOwn(user, conversationId).id(), true);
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
