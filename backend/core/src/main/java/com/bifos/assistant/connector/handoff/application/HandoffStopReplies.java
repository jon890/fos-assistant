package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 넘기기 카드에서 그 사이트의 일을 그만둔 뒤 비서가 같은 대화에서 짧게 마무리 답을 한 번 쓰게 한다. 문구는 고정하지 않고 비서가 그 일과 사이트에 맞게 쓴다.
 * 순서와 화면은 {@code docs/features/chat/mobile-default-chat/design.md} 의 「그만둔 뒤의 마무리 답」 이 갖는다.
 *
 * <p>마무리 turn 을 열지 못하면(대화에 도는 turn 이 있음, 에이전트를 쓸 수 없음, 배포 중) 지금처럼 그만뒀다는 알림 줄만 남긴다. 연 turn 이 실패해도
 * 같은 알림 줄을 남겨 그만둔 사실이 대화에 남게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class HandoffStopReplies {

    private static final String REPLY_FAILED = "마무리 답을 쓰지 못했어요.";
    /**
     * 마무리 turn 의 안내 끝말이다. 그 일은 이미 멈췄으니 도구를 부르지 않고, 대화의 다른 일은 멈추지 않게 한다. 「이 일은 그만할게요」 를 받은 비서가 다른
     * 에이전트에 맡긴 일을 멈춘 적이 있다(2026-12-04).
     */
    static final String REPLY_GUIDE = "이 일은 이미 멈췄으니 도구를 부르지 마세요. "
        + "그만둔 것을 받아들이고, 필요하면 언제든 다시 말해 달라는 짧은 마무리 답을 한두 문장으로만 써 주세요. "
        + "다른 일은 그대로 두세요.";

    private final ConversationAccess access;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;
    private final DeployIntake intake;


    /**
     * 마무리 turn 을 연다. 넘기기는 부르는 쪽이 이미 닫았다. 같은 넘기기를 처음 닫은 요청만 부르므로 답은 한 번이다.
     *
     * @param originExecutionId 그만둔 카드를 띄운 실행
     * @param notice turn 을 열지 못하거나 실패하면 대신 남길 알림 줄
     * @return turn 을 열었으면 참. 거짓이면 아무것도 남기지 않았으니 부르는 쪽이 알림 줄을 남긴다
     */
    boolean start(CurrentUser user, Long conversationId, Long originExecutionId, String site, HandoffNeed need, String notice) {
        Optional<Admission> admitted = Optional.empty();
        try {
            var conversation = access.requireOwn(user, conversationId);
            agents.requireStartable(user, agents.requireById(conversation.agentId()).code());
            admitted = intake.admitFollowUp();
            if (admitted.isEmpty()) {
                return false;
            }
            TurnHandle handle = turns.open(user.id(), conversationId);
            Admission admission = admitted.get();
            String text = replyText(site, need);
            try {
                tasks.start("handoff-stop-reply-" + conversationId, () -> run(user, conversationId, originExecutionId, handle, text, notice, admission));
            } catch (RuntimeException ex) {
                turns.close(handle);
                throw ex;
            }
            admitted = Optional.empty();
            return true;
        } catch (RuntimeException ex) {
            log.info("그만둔 뒤의 마무리 답을 열지 못해 알림 줄만 남긴다 conversationId={} kind={}", conversationId, codeOf(ex));
            return false;
        } finally {
            admitted.ifPresent(Admission::close);
        }
    }


    /**
     * 마무리 turn 의 입력이다. 사이트 이름을 앞에 두어 대화에 다른 일이 함께 있어도 비서가 그 사이트의 일만 가리키게 한다. 웹 {@code handoffDoneText} 의
     * 「다 했어요」 글과 같은 모양이다.
     */
    static String replyText(String site, HandoffNeed need) {
        return "[" + site + "] " + need.stoppedReply() + " " + REPLY_GUIDE;
    }


    private void run(
        CurrentUser user, Long conversationId, Long originExecutionId, TurnHandle handle, String text, String notice, Admission admission) {
        try (admission) {
            if (!chat.runStopReply(user, conversationId, handle, text, originExecutionId, event -> events.publish(conversationId, event))) {
                // 마지막 줄이 답 없는 질문이라 마무리 답이 그 질문의 답처럼 보인다. 알림 줄만 남긴다
                notices.post(conversationId, notice);
            }
        } catch (RuntimeException ex) {
            log.warn("그만둔 뒤의 마무리 답에 실패해 알림 줄을 남긴다 conversationId={} kind={}", conversationId, codeOf(ex));
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            events.publish(conversationId, ChatEvent.error(code.name(), REPLY_FAILED));
            notices.post(conversationId, notice);
        } finally {
            turns.close(handle);
        }
    }


    private static String codeOf(RuntimeException ex) {
        return ex instanceof ApiException api ? api.code().name() : ex.getClass().getSimpleName();
    }
}
