package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.domain.PaymentBundleHandoffs;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 넘기기 카드에서 그 사이트의 일을 그만둔 뒤 비서가 같은 대화에서 짧게 마무리 답을 한 번 쓰게 한다. 문구는 고정하지 않고 비서가 그 일과 사이트에 맞게 쓴다.
 * 순서와 화면은 {@code docs/features/chat/mobile-default-chat/design.md} 의 「그만둔 뒤의 마무리 답」 이 갖는다.
 *
 * <p>마무리 turn 을 열지 못하면(대화에 도는 turn 이 있음, 에이전트를 쓸 수 없음, 배포 중) 지금처럼 그만뒀다는 알림 줄만 남긴다. 연 turn 이 실패해도
 * 같은 알림 줄을 남겨 그만둔 사실이 대화에 남게 한다.
 *
 * <p>주문서 카드는 답이 도는 중에도 그만둘 수 있다. 그때는 도는 답에 사실만 알리고({@link TurnSteers#tellCardFact}), 전하지 못했을 때만 그 답이 닫힌 뒤 마무리
 * turn 을 한 번 연다. 미룬 것은 메모리에만 있다. 결제가 남긴 알림 줄이 이미 있어 서버가 다시 떠 잊어도 그만둔 사실은 대화에 남는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class HandoffStopReplies implements HeldContinuations {

    private static final String REPLY_FAILED = "마무리 답을 쓰지 못했어요.";
    /**
     * 마무리 turn 의 안내 끝말이다. 그 일은 이미 멈췄으니 도구를 부르지 않고, 대화의 다른 일은 멈추지 않게 한다. 「이 일은 그만할게요」 를 받은 비서가 다른
     * 에이전트에 맡긴 일을 멈춘 적이 있다(2026-12-04).
     */
    static final String REPLY_GUIDE = "이 일은 이미 멈췄으니 도구를 부르지 마세요. "
        + "그만둔 것을 받아들이고, 필요하면 언제든 다시 말해 달라는 짧은 마무리 답을 한두 문장으로만 써 주세요. "
        + "다른 일은 그대로 두세요.";
    /** 도는 답에 알리는 사실의 끝말이다. 어떻게 답할지는 비서가 정하므로 시키는 말을 넣지 않는다. */
    static final String SHEET_CLOSED = "그 주문서는 닫혔어요. 대화의 다른 일은 그대로예요.";

    private final ConversationAccess access;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;
    private final DeployIntake intake;
    private final TurnSteers steers;
    private final ExecutionAgentQuery executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final HandoffSiteNames siteNames;
    private final ConnectorActionRepository actions;
    /** 도는 답에 전하지 못해 그 답이 닫힌 뒤 열 마무리 답이다. 대화마다 미룬 순서대로 둔다. */
    private final Map<Long, Deque<StopReply>> deferred = new ConcurrentHashMap<>();


    /**
     * 열 마무리 답 하나다.
     *
     * @param notice 열지 못하거나 실패하면 남길 알림 줄. 이미 남긴 일이면 null 이다
     */
    private record StopReply(CurrentUser user, Long conversationId, Long originExecutionId, String text, String notice) {
    }

    private enum Opening {
        OPENED,
        /** 대화가 바쁘거나 배포 중이라 뒤에 열 수 있다. */
        LATER,
        FAILED
    }


    /**
     * 마무리 turn 을 연다. 넘기기는 부르는 쪽이 이미 닫았다. 같은 넘기기를 처음 닫은 요청만 부르므로 답은 한 번이다.
     *
     * @param originExecutionId 그만둔 카드를 띄운 실행
     * @param notice turn 을 열지 못하거나 실패하면 대신 남길 알림 줄
     * @return turn 을 열었으면 참. 거짓이면 아무것도 남기지 않았으니 부르는 쪽이 알림 줄을 남긴다
     */
    boolean start(CurrentUser user, Long conversationId, Long originExecutionId, String site, HandoffNeed need, String notice) {
        return open(new StopReply(user, conversationId, originExecutionId, replyText(site, need), notice)) == Opening.OPENED;
    }


    /**
     * 주문서 카드를 닫기 전에 부른다. 그 카드를 띄운 답이 지금 돌면 닫은 뒤 그 답에 알릴 일을 돌려준다. 사이트 이름은 남긴 탭의 주소에서 읽으므로 탭을 놓기 전에
     * 정한다. 하위 작업의 카드는 그 하위 작업을 그만두는 것으로 끝나므로 빈 값이다. 답이 이미 끝났을 때도 빈 값이고 알림 줄만 남는다.
     */
    Optional<Runnable> beforeOrderSheetStop(CurrentUser user, ConnectorAction action) {
        Long origin = action.originExecutionId();
        if (origin == null || subtaskExecutions.findSubtaskId(origin) != null) {
            return Optional.empty();
        }
        Long conversationId = action.conversationId();
        Long root = executions.treeRootIdsOf(List.of(origin)).get(origin);
        TurnHandle answer = root == null ? null : steers.answering(conversationId, root).orElse(null);
        if (answer == null) {
            return Optional.empty();
        }
        // 사이트 이름은 등록 도메인이나 플러그인 이름이다. 화면에서 읽은 상품과 가게 이름은 넣지 않는다
        String stopped = stoppedText(siteNames.reference(action), HandoffNeed.PAYMENT) + sheetOrder(user, action, root);
        StopReply reply = new StopReply(user, conversationId, origin, stopped + " " + REPLY_GUIDE, null);
        return Optional.of(() -> steers.tellCardFact(answer, root, stopped + " " + SHEET_CLOSED, () -> openWhenIdle(reply)));
    }


    /** 한 답이 주문서를 둘 이상 띄웠으면 몇 번째 것인지 적는다. 같은 주문서를 다시 넘긴 카드는 처음 띄운 순서를 쓴다. 하나뿐이면 빈 글이다. */
    private String sheetOrder(CurrentUser user, ConnectorAction action, Long root) {
        List<ConnectorAction> sheets = actions.findPaymentRoots(user.id(), action.conversationId()).stream()
            .filter(PaymentBundleHandoffs::closedByBundle).filter(row -> row.originExecutionId() != null).toList();
        Map<Long, Long> roots = executions.treeRootIdsOf(sheets.stream().map(ConnectorAction::originExecutionId).distinct().toList());
        List<Long> ofAnswer = sheets.stream()
            .filter(row -> root.equals(roots.get(row.originExecutionId())) && subtaskExecutions.findSubtaskId(row.originExecutionId()) == null)
            .map(ConnectorAction::id).sorted().toList();
        int index = ofAnswer.indexOf(action.paymentRootId());
        return ofAnswer.size() < 2 || index < 0 ? "" : " 한 답에서 띄운 주문서 " + ofAnswer.size() + "개 중 " + (index + 1) + "번째예요.";
    }


    @Override
    public Set<Long> conversations() {
        return Set.copyOf(deferred.keySet());
    }


    @Override
    public boolean start(Long conversationId) {
        for (StopReply reply = take(conversationId); reply != null; reply = take(conversationId)) {
            Opening opening = open(reply);
            if (opening == Opening.LATER) {
                defer(reply, true);
            }
            if (opening != Opening.FAILED) {
                return true;
            }
        }
        return false;
    }


    /** 미뤄 두면 도는 답이 닫힐 때 {@code NextTurnDispatcher} 가 연다. 넣는 사이에 이미 닫혔으면 그 자리가 지나갔으므로 지금 연다. */
    private void openWhenIdle(StopReply reply) {
        defer(reply, false);
        if (!turns.markOf(reply.conversationId()).running()) {
            start(reply.conversationId());
        }
    }


    private void defer(StopReply reply, boolean first) {
        deferred.compute(reply.conversationId(), (id, queue) -> {
            Deque<StopReply> next = queue == null ? new ArrayDeque<>() : queue;
            if (first) {
                next.addFirst(reply);
            } else {
                next.addLast(reply);
            }
            return next;
        });
    }


    private StopReply take(Long conversationId) {
        StopReply[] taken = new StopReply[1];
        deferred.computeIfPresent(conversationId, (id, queue) -> {
            taken[0] = queue.pollFirst();
            return queue.isEmpty() ? null : queue;
        });
        return taken[0];
    }


    private Opening open(StopReply reply) {
        Long conversationId = reply.conversationId();
        Optional<Admission> admitted = Optional.empty();
        try {
            var conversation = access.requireOwn(reply.user(), conversationId);
            agents.requireStartable(reply.user(), agents.requireById(conversation.agentId()).code());
            admitted = intake.admitFollowUp();
            if (admitted.isEmpty()) {
                return Opening.LATER;
            }
            TurnHandle handle = turns.open(reply.user().id(), conversationId);
            Admission admission = admitted.get();
            try {
                tasks.start("handoff-stop-reply-" + conversationId, () -> run(reply, handle, admission));
            } catch (RuntimeException ex) {
                turns.close(handle);
                throw ex;
            }
            admitted = Optional.empty();
            return Opening.OPENED;
        } catch (RuntimeException ex) {
            log.info("그만둔 뒤의 마무리 답을 열지 못했다 conversationId={} kind={}", conversationId, codeOf(ex));
            return ex instanceof ApiException api && api.code() == ErrorCode.CONVERSATION_BUSY ? Opening.LATER : Opening.FAILED;
        } finally {
            admitted.ifPresent(Admission::close);
        }
    }


    /**
     * 마무리 turn 의 입력이다. 사이트 이름을 앞에 두어 대화에 다른 일이 함께 있어도 비서가 그 사이트의 일만 가리키게 한다. {@link HandoffNeed#doneFor}
     * 의 「다 했어요」 글과 같은 모양이다.
     */
    static String replyText(String site, HandoffNeed need) {
        return stoppedText(site, need) + " " + REPLY_GUIDE;
    }


    private static String stoppedText(String site, HandoffNeed need) {
        return "[" + site + "] " + need.stoppedReply();
    }


    private void run(StopReply reply, TurnHandle handle, Admission admission) {
        Long conversationId = reply.conversationId();
        try (admission) {
            if (!chat.runStopReply(reply.user(), conversationId, handle, reply.text(), reply.originExecutionId(),
                event -> events.publish(conversationId, event))) {
                // 마지막 줄이 답 없는 질문이라 마무리 답이 그 질문의 답처럼 보인다. 알림 줄만 남긴다
                leaveNotice(reply);
            }
        } catch (RuntimeException ex) {
            log.warn("그만둔 뒤의 마무리 답에 실패해 알림 줄을 남긴다 conversationId={} kind={}", conversationId, codeOf(ex));
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            events.publish(conversationId, ChatEvent.error(code.name(), REPLY_FAILED));
            leaveNotice(reply);
        } finally {
            turns.close(handle);
        }
    }


    private void leaveNotice(StopReply reply) {
        if (reply.notice() != null) {
            notices.post(reply.conversationId(), reply.notice());
        }
    }


    private static String codeOf(RuntimeException ex) {
        return ex instanceof ApiException api ? api.code().name() : ex.getClass().getSimpleName();
    }
}
