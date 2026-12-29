package com.bifos.assistant.quality.startup.application.service;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.quality.application.DeployCheckCleaner;
import com.bifos.assistant.quality.application.EvalCleaner;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 자리({@code conversation.evaluation_session})가 생기기 전에 연 평가 대화를 한 번 지운다(docs/features/admin/admin-eval-service/design.md 의 「남긴
 * 대화와 비우지 못한 것」). 지울 때가 적히지 않아 그대로 두면 계속 쌓인다. 남은 대화가 없는 것을 확인한 뒤의 PR 에서 이 클래스를 뺀다.
 *
 * <p>평가 전용 사용자({@code app_user.evaluation})의 보통 대화만 지운다. 실제 사용자의 대화와 평가 사용자의 기본 대화방은 고르지 않는다. 새 평가는 대화를 여는
 * 트랜잭션에서 자리를 적으므로, 지우는 동안 연 대화도 들지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class LegacyEvalConversations {

    private final EvalDatabase database;
    private final AppUserRepository users;
    private final ConversationRepository conversations;
    private final DeployCheckCleaner conversationCleaner;
    private final EvalCleaner cleaner;


    /** 기동 뒤에 지우지 못한 대화를 같은 조건으로 다시 지운다. */
    @Scheduled(cron = "${assistant.quality.cleanup-cron}")
    void sweep() {
        if (database.open()) {
            drop();
        }
    }


    /** 자리가 빈 평가 대화를 지운다. 평가 DB 의 줄이나 시각은 보지 않는다. */
    void drop() {
        try {
            for (AppUser user : users.findByEvaluationTrue()) {
                CurrentUser evaluation = EvaluationUserService.asCurrentUser(user);
                List<Long> left = conversations.findIdsWithoutEvaluationSession(user.id(), ConversationPurpose.CHAT);
                long failed = left.stream().filter(conversationId -> !drop(evaluation, conversationId)).count();
                if (!left.isEmpty()) {
                    log.info("자리가 없는 지난 평가 대화를 지웠다 found={} failed={}", left.size(), failed);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("지난 평가 대화를 지우다 멈췄다. 다음 기동과 하루 정리가 다시 지운다", ex);
        }
    }


    /** 대화가 만든 예약 작업과 기억도 함께 비운다. 비우지 못했으면 대화를 남겨 다음에 다시 찾는다. */
    private boolean drop(CurrentUser evaluation, Long conversationId) {
        return cleaner.cleanQuestion(evaluation, conversationId, null, null) && conversationCleaner.dropConversation(evaluation, conversationId);
    }
}
