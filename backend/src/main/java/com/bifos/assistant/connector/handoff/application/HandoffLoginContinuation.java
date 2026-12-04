package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 읽기 전용 대화에서 사용자가 로그인이나 연결을 마쳤다고 알리면 같은 대화에서 이어 간다. 이어 가는 글은 웹 카드의 「다 했어요」 글({@code handoffDoneText})과 같다
 * (in-chat-login 설계 「PR1 카드의 자리(웹)」, 「PR5 연결 칸을 대화에서 받기」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class HandoffLoginContinuation {

    private static final String RESUME_FAILED = "로그인 뒤 작업을 이어 가지 못했어요. 다시 맡겨 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code LOGIN} 「다 했어요」 글의 가운데 문장과 같다. */
    private static final String LOGIN_DONE = "「내 브라우저」에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
    /** 웹 {@code handoff.ts} 의 {@code CONNECTION} 「다 했어요」 글의 가운데 문장과 같다. */
    private static final String CONNECTION_DONE = "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.";
    /** 웹 {@code handoffDoneText} 의 끝 말과 같다. */
    private static final String OTHERS_KEPT = "다른 일은 그대로 두세요.";

    private final ConversationAccess access;
    private final ConversationEntry entry;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;
    private final DeployIntake intake;


    boolean requiresServerResume(CurrentUser user, Long conversationId) {
        return !entry.writable(user, access.requireOwn(user, conversationId));
    }


    /**
     * 카드를 닫고 같은 대화에서 이어 간다. 이어 가기는 돌던 일에서 이어지는 실행이라, 배포가 끊길 일이 없다고 답한 뒤면 카드를 닫기 전에
     * {@code SERVICE_UPDATING} 으로 거절해 카드를 남긴다(무중단 배포 스펙 REQ4). 입장권은 이어 가기가 끝날 때까지 쥐어 배포가 기다리게 한다.
     */
    HandoffCloseResult resume(CurrentUser user, Long conversationId, HandoffNeed need, String site, BooleanSupplier close) {
        var conversation = access.requireOwn(user, conversationId);
        var agent = agents.requireById(conversation.agentId());
        agents.requireStartable(user, agent.code());
        Admission admission = intake.admitFollowUp()
            .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_UPDATING, "the service is updating"));
        boolean started = false;
        try {
            TurnHandle handle = turns.open(user.id(), conversationId);
            try {
                if (!close.getAsBoolean()) {
                    return HandoffCloseResult.ALREADY_CLOSED;
                }
                String text = doneText(site, need);
                tasks.start("login-continuation-" + conversationId, () -> run(user, conversationId, handle, text, admission));
                started = true;
                return HandoffCloseResult.RESUMED;
            } finally {
                if (!started) {
                    turns.close(handle);
                }
            }
        } finally {
            if (!started) {
                admission.close();
            }
        }
    }


    /**
     * 이어 가는 글이다. 웹 {@code handoffDoneText} 처럼 사이트 이름을 앞에 두고 다른 일은 두라는 말로 끝낸다. 대화에 멈춘 일이 여럿이어도 비서가 그
     * 사이트의 일만 이어 가게 한다.
     */
    static String doneText(String site, HandoffNeed need) {
        return "[" + site + "] " + (need == HandoffNeed.CONNECTION ? CONNECTION_DONE : LOGIN_DONE) + " " + OTHERS_KEPT;
    }


    private void run(CurrentUser user, Long conversationId, TurnHandle handle, String text, Admission admission) {
        try (admission) {
            chat.runContinuation(user, conversationId, handle, text, event -> events.publish(conversationId, event));
        } catch (RuntimeException ex) {
            log.warn("로그인 뒤 이어 가기에 실패했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            events.publish(conversationId, ChatEvent.error(code.name(), RESUME_FAILED));
            notices.post(conversationId, RESUME_FAILED);
        } finally {
            turns.close(handle);
        }
    }
}
