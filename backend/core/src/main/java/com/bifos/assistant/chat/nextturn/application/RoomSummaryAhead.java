package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 날이 바뀐 뒤 어제 쓴 기본 대화의 날을 미리 넘겨, 하루 첫 답이 어제 대화의 요약을 기다리지 않게 한다. 규칙은
 * {@code docs/features/chat/single-chat-ui/design.md} 의 「어제 요약 미리 만들기」 가 갖는다.
 *
 * <p>요약과 session 바꾸기는 첫 메시지와 같은 {@link RoomContext#rollIfNewDay} 가 한다. 그 대화의 turn 잠금을 쥔 채 돌아 도는 답과 겹치지 않고, 그 사이
 * 보낸 글은 대기 메시지가 되었다가 잠금을 풀 때 이어서 간다. 넘기지 못한 방은 첫 메시지가 넘긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoomSummaryAhead {

    /** 한 차례에 요약하는 방의 상한이다. 남은 방은 다음 차례에 본다. */
    static final int ROOMS_PER_RUN = 3;

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final AppUserRepository users;
    private final AgentRepository agents;
    private final SignInRevocation revocation;
    private final RoomContext roomContext;
    private final ConversationNotices notices;
    private final TurnCancellation turns;
    private final DeployIntake intake;
    private final BackgroundTasks background;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;

    /** 요약해 본 방과 그 날짜다. 실패한 방을 매 차례 다시 부르지 않게 한다. 메모리에만 두어 서버가 다시 뜨면 한 번 더 해 볼 수 있다. */
    private final Map<Long, LocalDate> attempted = new ConcurrentHashMap<>();

    /** 한 차례가 도는 중이다. 요약이 주기보다 오래 걸려도 차례가 겹치지 않는다. */
    private final AtomicBoolean running = new AtomicBoolean();


    /** 대화 정리와 같은 주기로 돈다. 모델을 기다리므로 예약 스레드를 붙잡지 않게 따로 돈다. */
    @Scheduled(cron = "${assistant.chat.purge-cron}")
    public void runScheduled() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            background.start("room-summary-ahead", () -> {
                try {
                    runOnce();
                } catch (RuntimeException ex) {
                    log.warn("어제 대화의 요약을 미리 만드는 차례가 실패했다", ex);
                } finally {
                    running.set(false);
                }
            });
        } catch (RuntimeException | Error ex) {
            running.set(false);
            log.warn("어제 대화의 요약을 미리 만들 스레드를 띄우지 못했다", ex);
        }
    }


    /** 한 차례다. 어제 쓴 방을 {@link #ROOMS_PER_RUN} 개까지 차례로 넘긴다. */
    public void runOnce() {
        LocalDate today = clock.instant().atZone(serviceTime.zone()).toLocalDate();
        attempted.values().removeIf(day -> !day.equals(today));
        int summarized = 0;
        for (Long conversationId : conversations.findIdsRunBetween(
            ConversationPurpose.ROOM,
            today.minusDays(1).atStartOfDay(serviceTime.zone()).toInstant(),
            today.atStartOfDay(serviceTime.zone()).toInstant())) {
            if (summarized >= ROOMS_PER_RUN) {
                return;
            }
            try {
                if (!attempted.containsKey(conversationId) && summarize(conversationId, today)) {
                    summarized++;
                }
            } catch (RuntimeException ex) {
                log.warn("어제 대화의 요약을 미리 만들지 못했다 conversationId={}", conversationId, ex);
            }
        }
    }


    /** 그 방의 날을 넘긴다. 지금 넘길 수 없는 방(답이 도는 중, 자리 없음, 배포 중)은 다음 차례에 다시 본다. 요약을 해 봤으면 참이다. */
    private boolean summarize(Long conversationId, LocalDate today) {
        Conversation found = conversations.findById(conversationId).orElse(null);
        AppUser user = found == null ? null : users.findById(found.userId()).orElse(null);
        Agent agent = found == null ? null : agents.findById(found.agentId()).orElse(null);
        if (user == null || user.evaluation() || revocation.revoked(user.email())
            || agent == null || agent.isDeleted() || !agent.enabled() || endsWithoutAnswer(conversationId)) {
            return false;
        }
        Optional<TurnHandle> opened = open(user.id(), conversationId);
        if (opened.isEmpty()) {
            return false;
        }
        try {
            attempted.put(conversationId, today);
            // 잠금을 잡은 뒤 다시 읽는다. 앞에서 읽은 뒤 첫 메시지가 날을 넘겼을 수 있다
            Conversation room = conversations.findById(conversationId).orElseThrow();
            roomContext.rollIfNewDay(
                new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()),
                agent, room, notice -> notices.publish(conversationId, notice));
            return true;
        } finally {
            turns.close(opened.get());
        }
    }


    /** 사용자 대화 자리를 남긴 채 그 대화의 잠금을 잡는다. 입장권은 자리를 얻을 때까지만 쥔다. */
    private Optional<TurnHandle> open(Long userId, Long conversationId) {
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            return Optional.empty();
        }
        try (Admission admission = admitted.get()) {
            return Optional.of(turns.openBackground(userId, conversationId));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.USER_BUSY) {
                return Optional.empty();
            }
            throw ex;
        }
    }


    /**
     * 답을 받지 못한 질문으로 끝난 방인가. 요약 줄이 그 질문 뒤에 남으면 화면이 「다시 시도」 를 그리지 않으므로 첫 메시지나 다시 시도에 맡긴다.
     */
    private boolean endsWithoutAnswer(Long conversationId) {
        long question = lastIdOf(conversationId, MessageRole.USER);
        return question > lastIdOf(conversationId, MessageRole.ASSISTANT);
    }


    private long lastIdOf(Long conversationId, MessageRole role) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, role, PageRequest.of(0, 1)).stream()
            .mapToLong(message -> message.id())
            .findFirst()
            .orElse(0L);
    }
}
