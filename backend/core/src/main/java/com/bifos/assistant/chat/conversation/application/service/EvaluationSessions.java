package com.bifos.assistant.chat.conversation.application.service;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.EvaluationConversation;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 평가 대화의 자리({@link EvaluationSession})를 읽고 바꾼다.
 *
 * <p>바꾸는 일은 모두 대화 줄을 잠근 뒤 칸을 다시 읽고 쓴다. 기본 대화방을 함께 쓰는 두 주인이 서로의 줄을 덮지 않는다. 평가 전용 사용자의 지우지 않은 대화에만 적히므로
 * 실제 사용자의 대화는 이 칸을 가질 수 없고, 이 칸으로 지울 것을 찾는 정리에도 들지 않는다.
 */
@Service
@RequiredArgsConstructor
public class EvaluationSessions {

    private final ConversationRepository conversations;
    private final Clock clock;


    /**
     * 그 주인이 이 대화를 쓰기 시작한다고 적는다. 대화를 여는 트랜잭션에서 부르고, 기본 대화방은 쓰기 전에 부른다.
     *
     * @param model 이 대화의 실행을 고정할 모델. 고정하지 않으면 null
     * @throws IllegalStateException 평가 전용 사용자의 지우지 않은 대화가 아니다
     */
    @Transactional
    public void hold(Long conversationId, UUID owner, Instant since, ModelChoice model) {
        if (model != null && model.usesDefaultModel()) {
            throw new IllegalArgumentException("a pinned model needs both provider and model");
        }
        change(conversationId, session -> session.heldBy(owner, since, model));
    }


    /** 대화를 열고 같은 트랜잭션에서 {@link #hold} 한다. */
    @Transactional
    public Conversation open(Supplier<Conversation> opening, UUID owner, ModelChoice model) {
        Conversation opened = opening.get();
        hold(opened.id(), owner, clock.instant(), model);
        return opened;
    }


    /** 그 주인이 대화 밖에 만든 것을 바로 적는다. 줄이 이미 비워졌어도 다시 적어 다음 정리가 찾게 한다. */
    @Transactional
    public void made(Long conversationId, UUID owner, MadeThing thing) {
        change(conversationId, session -> session.made(owner, thing, clock.instant()));
    }


    /** 그 주인의 모델 고정만 푼다. 다른 주인도 쓰는 기본 대화방에서 비우지 못한 것이 남아도 다음 실행이 앞 모델로 돌지 않게 한다. */
    @Transactional
    public void unpin(Long conversationId, UUID owner) {
        change(conversationId, session -> session.unpinned(owner));
    }


    /**
     * 그 주인의 것을 다 비웠다고 적는다. 같은 쓰기에서 지울 때도 적어, 둘 사이에 멈춰도 지울 근거가 남는다. 이미 적힌 지울 때는 바꾸지 않고, 기본 대화방에는 적지 않는다.
     */
    @Transactional
    public void cleaned(Long conversationId, UUID owner, Instant deleteAfter) {
        changeIn(conversationId, (room, session) -> room ? session.cleaned(owner) : session.cleaned(owner).deletedAfter(deleteAfter));
    }


    /** 지울 때를 적는다. 이미 적혀 있으면 바꾸지 않고, 기본 대화방에는 적지 않는다. */
    @Transactional
    public void deleteAfter(Long conversationId, Instant at) {
        changeIn(conversationId, (room, session) -> room ? session : session.deletedAfter(at));
    }


    /** 이 대화의 자리다. 칸이 비었으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<EvaluationSession> find(Long conversationId) {
        return conversations.findEvaluationConversation(conversationId).map(EvaluationConversation::session);
    }


    /** 평가 전용 사용자의 지우지 않은 대화 가운데 이 칸이 있는 것이다. 다른 사용자를 넘기면 비어 있다. */
    @Transactional(readOnly = true)
    public List<EvaluationConversation> of(Long evaluationUserId) {
        return conversations.findEvaluationConversations(evaluationUserId);
    }


    private void change(Long conversationId, UnaryOperator<EvaluationSession> change) {
        changeIn(conversationId, (room, session) -> change.apply(session));
    }


    private void changeIn(Long conversationId, Change change) {
        EvaluationConversation locked = conversations.lockEvaluationConversation(conversationId)
            .orElseThrow(() -> new IllegalStateException("conversation does not exist"));
        EvaluationSession current = locked.session();
        EvaluationSession next = change.apply(locked.room(), current == null ? EvaluationSession.empty() : current);
        if (!next.equals(current) && conversations.writeEvaluationSession(conversationId, next) != 1) {
            throw new IllegalStateException("not a live conversation of an evaluation user");
        }
    }


    /** 기본 대화방인지 보고 자리를 바꾼다. */
    @FunctionalInterface
    private interface Change {

        EvaluationSession apply(boolean room, EvaluationSession session);
    }
}
