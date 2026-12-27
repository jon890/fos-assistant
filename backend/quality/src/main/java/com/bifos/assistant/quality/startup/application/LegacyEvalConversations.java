package com.bifos.assistant.quality.startup.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.quality.application.DeployCheckCleaner;
import com.bifos.assistant.quality.application.EvalCleaner;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 평가 결과를 평가 DB 로 옮기며 결과 줄을 잃은 평가 대화를 한 번 지운다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」). 지울 때를
 * 아는 줄이 없어져 그대로 두면 계속 쌓인다. 남은 대화가 없는 것을 확인한 뒤의 PR 에서 이 클래스를 뺀다.
 *
 * <p>평가 전용 사용자({@code app_user.evaluation})의 보통 대화만 지운다. 실제 사용자의 대화는 고르지 않고, 평가 사용자의 기본 대화방은 두고 비우기만 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class LegacyEvalConversations {

    private final EvalDatabase database;
    private final EvalRunStore runs;
    private final AppUserRepository users;
    private final ConversationRepository conversations;
    private final RoomConversations rooms;
    private final DeployCheckCleaner conversationCleaner;
    private final EvalCleaner cleaner;
    private final Clock clock;
    private volatile Instant startedAt;


    /** 이번 서버가 뜬 때를 적는다. 평가 DB 에 실행이 없을 때의 기준이다. */
    void serverStarted() {
        startedAt = clock.instant();
    }


    /** 하루 정리가 지우지 못한 대화를 같은 조건으로 다시 지운다. */
    @Scheduled(cron = "${assistant.quality.cleanup-cron}")
    void sweep() {
        if (database.open()) {
            drop();
        }
    }


    /**
     * 평가 DB 의 첫 실행이 시작한 때와 이번 서버가 뜬 때 가운데 이른 쪽보다 먼저 만든 대화를 지운다. 실행 줄을 대화보다 먼저 만들므로, 지우는 동안 연 새 평가의 대화는
     * 읽는 순서와 상관없이 들지 않는다.
     */
    void drop() {
        try {
            Instant before = runs.firstStartedAt().filter(first -> first.isBefore(startedAt)).orElse(startedAt);
            for (AppUser user : users.findByEvaluationTrue()) {
                CurrentUser evaluation = EvaluationUserService.asCurrentUser(user);
                List<Long> left = conversations.findByUserIdAndPurposeAndDeletedAtIsNullAndCreatedAtBefore(user.id(), ConversationPurpose.CHAT, before)
                    .stream().map(Conversation::id).toList();
                long failed = left.stream().filter(conversationId -> !drop(evaluation, conversationId)).count();
                if (!left.isEmpty()) {
                    log.info("결과 줄이 없는 지난 평가 대화를 지웠다 found={} failed={}", left.size(), failed);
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


    /** 평가를 받기 전에 평가 사용자의 기본 대화방이 만든 것을 비운다. 대화방은 지우지 않는다. 실행이 하나라도 있으면 새 평가가 스스로 비우므로 하지 않는다. */
    void cleanRooms() {
        if (runs.firstStartedAt().isPresent()) {
            return;
        }
        for (AppUser user : users.findByEvaluationTrue()) {
            CurrentUser evaluation = EvaluationUserService.asCurrentUser(user);
            try {
                rooms.find(user.id()).map(Conversation::id).ifPresent(room -> cleaner.cleanQuestion(evaluation, room, null, null));
            } catch (RuntimeException ex) {
                log.warn("평가 사용자의 기본 대화방을 비우지 못했다 userId={}", user.id(), ex);
            }
        }
    }
}
