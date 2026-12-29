package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.SteerSettlement;
import com.bifos.assistant.chat.turn.application.dto.SteerView;
import com.bifos.assistant.chat.turn.application.port.TurnSteerLedger;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.RunningDelegationQueries;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * steer 말풍선의 상태와 대기 줄의 steer 칸을 저장하는 자리다(ADR-20261116 / run-steer). 끝난 방식마다 말풍선이 어떤 상태가 되는지는 여기서 정하고,
 * 언제 끼우고 언제 어떤 방식으로 정리할지는 {@code TurnSteers} 가 정한다.
 *
 * <p>{@link NextTurnDispatcher} 를 주입하지 않는다. turn 을 돌리는 쪽이 이것을 부르므로, 주입하면 빈 순환이 생긴다. 다음 turn 은
 * 부르는 쪽이 정한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SteerLedger implements TurnSteerLedger {

    private final PendingMessageStore pendingMessages;
    private final ChatMessageRepository messages;
    private final ConversationRepository conversations;
    private final ConversationEventHub hub;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final RunningDelegationQueries delegations;
    private final UnattendedOrigins origins;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;


    /**
     * 끝난 turn 의 「전달됨」 말풍선을 끝난 방식대로 정리한다(설계의 「turn 이 끝날 때」). 말풍선 상태 변경, 대기 줄 앞에 넣기, 멈춤은 한 트랜잭션이다.
     * 실패하면 예외를 올린다. 다시 정리하는 것은 부르는 쪽({@code TurnSteers})이 한다.
     */
    @Override
    public void settle(Long rootExecutionId, Long conversationId, SteerSettlement settlement) {
        List<ChatMessage> changed = transactions.execute(status -> {
            List<ChatMessage> unsent = settleStopping(
                rootExecutionId, conversationId, settlement.kind() == SteerSettlement.Kind.STOPPED || stopped(rootExecutionId));
            List<ChatMessage> delivered = messages.findBySteerExecutionIdAndSteerStateOrderByIdAsc(rootExecutionId, SteerState.DELIVERED);
            if (delivered.isEmpty()
                || settlement.kind() == SteerSettlement.Kind.COMPLETED && settlement.pendingSteer() == null) {
                return unsent;
            }
            boolean completed = settlement.kind() == SteerSettlement.Kind.COMPLETED;
            List<ChatMessage> chosen = completed ? returned(delivered, settlement.pendingSteer()) : delivered;
            if (completed) {
                chosen.forEach(message -> message.changeSteerState(SteerState.CARRIED_OVER));
            } else {
                markStopped(delivered, settlement);
            }
            boolean evaluation = origins.evaluation(rootExecutionId);
            List<PendingMessages.Carried> carried = chosen.stream()
                .map(message -> new PendingMessages.Carried(message.id(), message.content(), evaluation))
                .toList();
            pendingMessages.change(conversationId, queue -> {
                PendingMessages prepended = queue.prependCarried(carried, clock.instant());
                return completed ? prepended : prepended.withHeld(true);
            });
            List<ChatMessage> all = new ArrayList<>(unsent);
            all.addAll(chosen);
            return all;
        });
        announceRows(conversationId, changed);
    }


    /**
     * 그 turn 을 멈추려던 답 중 글을 turn 끝에서 정리한다(mid-turn-message 설계 「중지」). 트랜잭션 안에서 부른다.
     *
     * <p>중지로 끝났거나 줄이 멈췄으면 순수한 중지 글은 그 turn 안의 「멈췄어요」 행이 되고, 이어서 할 요청이 있는 글은 줄이 멈췄어도 먼저 보낼 글이 된다. 중지가 아닌
     * 끝이면 순수한 중지 글은 「이미 답이 끝났어요」 행이고, 이어서 할 요청이 있는 글은 다음 차례로 넘긴다. 멈추지 못해 끼우려다 거절된 순수한 중지 글은 중지로 끝났을 때만
     * 「멈췄어요」 행이 된다. 행은 답 행보다 뒤에 저장되므로 멈춘 답 아래에 온다.
     *
     * @return 새로 만든 행
     */
    private List<ChatMessage> settleStopping(Long rootExecutionId, Long conversationId, boolean stopped) {
        List<ChatMessage> saved = new ArrayList<>();
        Long ownerId = conversations.findById(conversationId).map(Conversation::userId).orElse(null);
        pendingMessages.change(conversationId, queue -> {
            PendingMessages next = queue;
            boolean halted = stopped || queue.held();
            for (PendingMessage item : queue.items()) {
                if (!rootExecutionId.equals(item.judgedExecutionId())) {
                    continue;
                }
                if (item.failedStopOf(rootExecutionId)) {
                    // 끼우기 응답을 기다리는 글은 그 응답이 정한다. 답이 중지로 끝나지 않았으면 전처럼 다음 차례로 간다
                    if (stopped && !item.steering()) {
                        saved.add(messages.save(ChatMessage.fromSteer(conversationId, ownerId, item.content(), rootExecutionId, SteerState.STOPPED,
                            null, clock.instant())));
                        next = next.without(List.of(item.id()));
                    }
                } else if (item.judgment() == PendingJudgment.STOPPING) {
                    saved.add(messages.save(ChatMessage.fromSteer(conversationId, ownerId, item.content(), rootExecutionId,
                        halted ? SteerState.STOPPED : SteerState.ALREADY_DONE, null, clock.instant())));
                    next = next.without(List.of(item.id()));
                } else if (item.judgment() == PendingJudgment.STOPPING_THEN_SEND) {
                    next = next.withJudgment(item.id(), halted ? PendingJudgment.SEND_FIRST : PendingJudgment.CARRY, rootExecutionId, null);
                }
            }
            return next;
        });
        return saved;
    }


    /** 그 루트 실행이 중지로 끝났다. 실행 줄은 turn 잠금을 풀기 전에 취소로 적히므로 끝난 turn 에서는 값이 바뀌지 않는다. */
    boolean stopped(Long rootExecutionId) {
        return executions.findById(rootExecutionId).filter(row -> row.status() == ExecutionStatus.CANCELLED).isPresent();
    }


    /**
     * 비서에게 보내지 않는 답 중 글을 그 turn 안의 행으로 남기고 대기 줄에서 뺀다. 「멈췄어요」 와 「이미 답이 끝났어요」 다(mid-turn-message 설계
     * 「말풍선의 한 줄」). 행과 줄 바꾸기는 한 트랜잭션이다.
     *
     * @param rootExecutionId 그 글을 보낼 때 돌던 turn 의 루트 실행
     */
    public Optional<SteerState> recordUnsent(
        Conversation conversation, Long pendingId, String text, Long userId, Long rootExecutionId, Function<PendingMessages, SteerState> decide) {
        return showUnsent(conversation, transactions.execute(status -> storeUnsent(conversation, pendingId, text, userId, rootExecutionId, decide)));
    }


    /**
     * 답은 두고 맡긴 일 하나만 그만둔 글을 「멈췄어요」 행으로 남기고, 그 글이 답을 멈춘 글이 아니라고 그때 돌던 실행에 적는다. 행과 기록은 한
     * 트랜잭션이라, 적지 못하면 행도 남기지 않고 예외를 올린다. 그러면 부르는 쪽이 글을 비서에게 보낸다.
     *
     * @param current 대기 줄의 그 글이 판단한 그대로인가. 아니면 남기지 않는다
     */
    Optional<SteerState> recordWorkStopped(Conversation conversation, PendingMessage item, Long userId, Predicate<PendingMessages> current) {
        Long root = item.judgedExecutionId();
        return showUnsent(conversation, transactions.execute(status -> {
            // 끊긴 실행을 정리하는 쪽이 실행 줄 다음에 대화 줄을 잠근다. 서로 기다리지 않게 같은 순서로 잠근다
            executions.lockById(root);
            ChatMessage saved = storeUnsent(conversation, item.id(), item.content(), userId, root, queue -> current.test(queue) ? SteerState.STOPPED : null);
            if (saved != null) {
                questions.stoppedWork(root, saved.id());
            }
            return saved;
        }));
    }


    /** 트랜잭션 안에서 부른다. 남기지 않기로 했으면 null 이다. */
    private ChatMessage storeUnsent(
        Conversation conversation, Long pendingId, String text, Long userId, Long rootExecutionId, Function<PendingMessages, SteerState> decide) {
        SteerState[] state = {null};
        pendingMessages.change(conversation.id(), queue -> {
            state[0] = decide.apply(queue);
            return state[0] == null ? queue : queue.without(List.of(pendingId));
        });
        return state[0] == null ? null
            : messages.save(ChatMessage.fromSteer(conversation.id(), userId, text, rootExecutionId, state[0], null, clock.instant()));
    }


    /** 저장을 마친 뒤 화면에 알린다. */
    private Optional<SteerState> showUnsent(Conversation conversation, ChatMessage saved) {
        if (saved == null) {
            return Optional.empty();
        }
        publishSteer(conversation, saved);
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
        return Optional.of(saved.steerState());
    }


    /**
     * 중지나 결과 모름으로 끝난 turn 의 말풍선 상태를 정한다. 모두 멈춘 대기 줄로 되돌리는 것은 같다.
     *
     * <p>중지했는데 Hermes 가 돌려준 글({@code pending_steer})과 뒤쪽 묶음이 글자로 맞으면 그 글들은 들어가지 않은 것이라 「전달 안 됨」 이고,
     * 앞 글은 들어갔는지 모른다. 맞는 묶음이 없거나 돌려준 글이 없으면 모두 「전달됐는지 확인 못 함」 이다. 완료와 달리 맞지 않을 때 모두
     * 「전달 안 됨」 으로 보내지 않는다. 들어갔을 수 있는 글을 들어가지 않았다고 보이면 사람이 같은 지시를 다시 보낼 수 있다(스펙 DECISION2).
     */
    private static void markStopped(List<ChatMessage> delivered, SteerSettlement settlement) {
        List<ChatMessage> notDelivered = settlement.kind() == SteerSettlement.Kind.STOPPED
            && settlement.pendingSteer() != null
                ? matchedTail(delivered, settlement.pendingSteer())
                : List.of();
        delivered.forEach(message -> message.changeSteerState(
            notDelivered.contains(message) ? SteerState.NOT_DELIVERED : SteerState.UNCONFIRMED));
    }


    /**
     * 돌아온 글과 맞는 말풍선이다. Hermes 는 넣지 못한 글을 받은 순서대로 줄바꿈으로 이어 돌려준다. 앞 글은 이미 들어갔을 수 있어
     * 뒤쪽 묶음 가운데 이은 글이 같은 가장 긴 것을 고른다. 맞는 묶음이 없으면 글을 잃지 않게 모두 고른다(스펙 DECISION18).
     */
    static List<ChatMessage> returned(List<ChatMessage> delivered, String pendingSteer) {
        List<ChatMessage> matched = matchedTail(delivered, pendingSteer);
        return matched.isEmpty() ? delivered : matched;
    }


    /** 이은 글이 돌려준 글과 같은 가장 긴 뒤쪽 묶음이다. 없으면 빈 목록이다. */
    static List<ChatMessage> matchedTail(List<ChatMessage> delivered, String pendingSteer) {
        String target = pendingSteer.strip();
        for (int from = 0; from < delivered.size(); from++) {
            List<ChatMessage> tail = delivered.subList(from, delivered.size());
            String joined = tail.stream().map(ChatMessage::content).collect(Collectors.joining("\n")).strip();
            if (joined.equals(target)) {
                return List.copyOf(tail);
            }
        }
        return List.of();
    }


    /**
     * 말풍선이 이미 있는 글로 차례를 열 때 그 말풍선의 한 줄을 바꾼다(mid-turn-message 설계 「말풍선의 한 줄」, 스펙 DECISION14). 사람이 멈춘 줄에서
     * 「보내기」 로 보낸 「전달됐는지 확인 못 함」, 「전달 안 됨」 은 「다음 차례로 넘어감」 이고, 받았던 글은 「답이 끝나서 이어서 할게요」 다. 나머지는 그대로
     * 둔다.
     */
    @Override
    public void carryForward(Long conversationId, List<Long> messageIds) {
        messages.findAllById(messageIds).forEach(message -> {
            SteerState state = message.steerState();
            if (state == SteerState.UNCONFIRMED || state == SteerState.NOT_DELIVERED) {
                message.changeSteerState(SteerState.RESENT);
            } else if (state == SteerState.DELIVERED) {
                message.changeSteerState(SteerState.CARRIED_OVER);
            }
        });
    }


    @Override
    public void announce(Conversation conversation, List<Long> messageIds) {
        messages.findAllById(messageIds).forEach(message -> publishSteer(conversation, message));
    }


    /** 서버가 끼우기 답을 받기 전에 멈춰 남은 「끼우는 중」 글을 받았는지 모르는 글로 정리한다. */
    @Override
    public void resolveStaleSteering(Long conversationId) {
        Conversation conversation = conversations.findById(conversationId).orElse(null);
        if (conversation == null) {
            return;
        }
        pendingMessages.read(conversationId).items().stream()
            .filter(PendingMessage::steering)
            .forEach(item -> unknown(conversation, item.id(), item.content(), conversation.userId(), null));
    }


    /**
     * 기동할 때 남은 「끼우는 중」 글을 정리한다. 재시작 정리({@code RestartReconciler}, {@code @Order(0)})와 다음 turn 깨우기보다 먼저
     * 돈다. 재시작 정리 설정과 상관없이 돈다. 한 대화가 실패해도 다음 대화를 이어 간다.
     *
     * <p>「전달됨」 말풍선은 훑지 않는다. 도는 중에 서버가 멈춘 turn 은 재시작 정리가 줄을 적으며 정리하고, 끝난 turn 의 「전달됨」 은 완료로
     * 정리해 남긴 것이라 되돌리면 이미 따른 지시가 다시 실행될 수 있다.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(-1)
    public void onStartup() {
        for (Long conversationId : conversations.findIdsWithPendingMessages()) {
            try {
                if (pendingMessages.read(conversationId).blockedBySteering()) {
                    resolveStaleSteering(conversationId);
                    releaseStaleJudgments(conversationId);
                }
            } catch (RuntimeException ex) {
                log.warn("남은 끼우는 중 글을 정리하지 못했다 conversationId={}", conversationId, ex);
            }
        }
    }


    /**
     * 판단 스레드가 사라진 뒤 남은 판단 표시를 사람이 고르는 쪽에 둔다(mid-turn-message 설계 「실패와 일관성」). 판단 중이던 글은 「나중에」, 멈추는 중이던 글은
     * 멈춘 줄의 보통 글이다. 다시 뜬 뒤 그 turn 이 이어지는지 알 수 없어 멈추거나 넣지 않는다.
     */
    public void releaseStaleJudgments(Long conversationId) {
        boolean[] changed = {false};
        pendingMessages.change(conversationId, queue -> {
            PendingMessages next = queue;
            for (PendingMessage item : queue.items()) {
                if (item.judgment() == PendingJudgment.JUDGING) {
                    next = next.withJudgment(item.id(), PendingJudgment.LATER, item.judgedExecutionId(), null);
                    changed[0] = true;
                } else if (item.stopping()) {
                    next = next.withJudgment(item.id(), null, null, null).withHeld(true);
                    changed[0] = true;
                }
            }
            return next;
        });
        if (changed[0]) {
            conversations.findById(conversationId).ifPresent(conversation -> hub.publish(conversationId, ChatEvent.pending(conversation.publicId())));
        }
    }


    private void announceRows(Long conversationId, List<ChatMessage> changed) {
        if (changed == null || changed.isEmpty()) {
            return;
        }
        conversations.findById(conversationId).ifPresent(conversation -> {
            changed.forEach(message -> publishSteer(conversation, message));
            hub.publish(conversationId, ChatEvent.pending(conversation.publicId()));
        });
    }


    /**
     * Hermes 가 받았다. 대기 글을 빼고 「전달됨」 말풍선을 한 트랜잭션에 저장한다.
     *
     * @param executionId 끼워 넣은 turn 의 루트 실행
     */
    @Override
    public void accept(
        Conversation conversation, Long pendingId, String text, Long userId, Long executionId, SteerChild child) {
        ChatMessage saved = transactions.execute(status -> {
            removePending(conversation.id(), pendingId);
            return messages.save(ChatMessage.fromSteer(
                conversation.id(), userId, text, executionId, SteerState.DELIVERED, child, clock.instant()));
        });
        publishSteer(conversation, saved);
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
    }


    /**
     * Hermes 가 받지 않았다. 「끼우는 중」 표시를 지우고 「나중에」 로 두어 그 글이 답이 끝난 뒤 다음 차례로 가게 한다. 답이 아직 돌면 「지금 반영」 으로 다시
     * 넣을 수 있다(mid-turn-message 스펙 DECISION17).
     *
     * <p>멈추지 못한 순수한 중지 글은 그 사실을 남겨 turn 끝의 정리가 보게 한다. 그 답이 이미 중지로 끝났으면 정리가 지나갔으므로 여기서 「멈췄어요」 행으로 바꾼다.
     */
    @Override
    public void reject(Conversation conversation, Long pendingId) {
        ChatMessage saved = transactions.execute(status -> {
            ChatMessage[] row = {null};
            pendingMessages.change(conversation.id(), queue -> {
                PendingMessage item = queue.find(pendingId).orElse(null);
                if (item == null) {
                    return queue;
                }
                Long root = item.judgedExecutionId();
                boolean failedStop = item.failedStopOf(root);
                // 정리와 엇갈리지 않게 대화 줄 잠금 안에서 읽는다(rule-68)
                if (failedStop && stopped(root)) {
                    row[0] = messages.save(ChatMessage.fromSteer(
                        conversation.id(), conversation.userId(), item.content(), root, SteerState.STOPPED, null, clock.instant()));
                    return queue.without(List.of(pendingId));
                }
                return queue.withSteering(pendingId, false)
                    .withJudgment(pendingId, PendingJudgment.LATER, root, failedStop ? item.judgedSince() : null);
            });
            return row[0];
        });
        if (saved != null) {
            publishSteer(conversation, saved);
        }
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
    }


    /**
     * Hermes 가 받았는지 모른다. 「전달됐는지 확인 못 함」 말풍선을 남기고 같은 글을 말풍선 번호를 붙여 줄 앞에 되돌려 멈춘다. 같은 지시가
     * 두 번 실행되지 않게 사람이 고른다(스펙 DECISION23).
     */
    @Override
    public void unknown(Conversation conversation, Long pendingId, String text, Long userId, Long executionId) {
        ChatMessage saved = transactions.execute(status -> {
            removePending(conversation.id(), pendingId);
            ChatMessage message = messages.save(ChatMessage.fromSteer(
                conversation.id(), userId, text, executionId, SteerState.UNCONFIRMED, null, clock.instant()));
            pendingMessages.change(conversation.id(), queue -> queue
                .prependCarried(List.of(new PendingMessages.Carried(message.id(), text, origins.evaluation(executionId))), clock.instant())
                .withHeld(true));
            return message;
        });
        publishSteer(conversation, saved);
        hub.publish(conversation.id(), ChatEvent.pending(conversation.publicId()));
    }


    @Override
    public boolean delegationRunning(Long conversationId) {
        return delegations.existsByConversationIdAndStatusAndDelegationKeyIsNotNull(conversationId, ExecutionStatus.RUNNING);
    }


    /** 대기 글을 뺀다. 없으면 받은 응답과 어긋난 것이라 경고만 남긴다. 「끼우는 중」 글은 취소를 막아 생기지 않아야 한다. */
    private void removePending(Long conversationId, Long pendingId) {
        pendingMessages.change(conversationId, queue -> {
            if (queue.find(pendingId).isEmpty()) {
                log.warn("끼운 글이 대기 줄에 없다 conversationId={} pendingId={}", conversationId, pendingId);
                return queue;
            }
            return queue.without(List.of(pendingId));
        });
    }


    void publishSteer(Conversation conversation, ChatMessage message) {
        hub.publish(
            conversation.id(),
            ChatEvent.steer(
                conversation.publicId(), message.id(), message.content(), message.steerExecutionId(), SteerView.of(message)));
    }
}
