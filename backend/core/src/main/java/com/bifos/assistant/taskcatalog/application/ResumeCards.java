package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.application.BriefingResumeJudge;
import com.bifos.assistant.task.application.BriefingStops;
import com.bifos.assistant.task.application.dto.OpenFilter;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.port.ResumeMarks;
import com.bifos.assistant.taskcatalog.application.dto.ResumeCard;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 맡길 일 탭의 "이어서 하기" 다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」, 「이어 하기(PR3)」, 「숨기기와 시작 기록(PR3)」).
 *
 * <p>하다 만 일은 아침 브리핑과 같은 멈춘 일 판정({@link BriefingStops#collectOpen})으로 그 자리에서 모은다. 짚은 기록은 보지 않고, 탭에서 숨기거나 다시 시킨 멈춤과 브리핑에서
 * 다시 시킨 멈춤을 뺀다. [이어 하기] 는 브리핑 이어 하기의 판정과 다시 시키기 흐름({@link BriefingResume})을 쓰고 누른 표시만 판단 피드백 사건으로 적는다.
 * 모든 경로가 요청자의 기록만 읽고 쓴다. 화면이 보낸 대화 번호는 받지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeCards {

    /** 멈춘 지 이만큼이 안 된 일만 넣는다. 아침 브리핑과 같은 7일이다(스펙 DECISION27). */
    static final Duration WINDOW = Duration.ofDays(7);
    /** 브리핑이 다시 시켰거나 놓은 표시를 보는 기간이다. 7일 창에 하루를 더한다. */
    static final Duration MARKS = Duration.ofDays(8);
    private static final int REQUEST_KEY_MAX = 100;
    private static final String ACTION = "action:";
    private static final String ASK = "ask:";
    private static final String QUESTION = "question:";

    private final BriefingStops stops;
    private final BriefingResume resumes;
    private final BriefingResumeJudge judge;
    private final CatalogStopLedger ledger;
    private final ProactiveCheckRepository checks;
    private final StoppedWorkReads works;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final OwnConversations conversations;
    private final RoomConversations rooms;
    private final AppUserRepository users;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;


    /** 지금 하다 만 일의 카드다. 멈춘 때 순이다. 멈춘 자리를 읽느라 CDP 를 부를 수 있다. */
    public List<ResumeCard> list(CurrentUser user) {
        Instant now = clock.instant();
        return stops.collectOpen(user, now, WINDOW, filter(user.id(), now), true).stream()
            .map(stop -> new ResumeCard(stop.lead(), stop.name(), stop.place(), stop.stoppedAt()))
            .toList();
    }


    /** 지금 하다 만 일의 이름 후보다. 비서 제안의 입력이 같은 일을 다시 내지 않게 쓴다. 멈춘 자리를 읽지 않아 CDP 를 부르지 않는다. */
    public List<String> names(CurrentUser user) {
        Instant now = clock.instant();
        return stops.collectOpen(user, now, WINDOW, filter(user.id(), now), false).stream().map(Stop::name).toList();
    }


    /**
     * 그 카드의 일을 이어 한다. 지금 하다 만 일에 그 열쇠가 있으면 브리핑 [이어 하기] 와 같은 판정과 흐름을 쓴다. 없으면 요청자의 기록에서 그 열쇠의 대화를 찾아
     * 풀린 까닭으로 답한다. 찾지 못하면 남의 열쇠와 없는 열쇠가 같게 {@code STOPPED} 다.
     *
     * @throws ApiException 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}, 넣기 전에 실패하면 {@code INTERNAL_ERROR}
     */
    public ResumeAnswer resume(CurrentUser user, String key) {
        Instant now = clock.instant();
        Optional<Stop> work = workOf(user, now, key);
        if (work.isEmpty()) {
            return ResumeAnswer.of(conversationOf(user, key)
                .map(conversationId -> judge.settledOutcome(user, key, conversationId, now))
                .orElse(ResumeOutcome.STOPPED));
        }
        return resumes.resume(user, new CatalogMarks(user.id(), work.get(), rooms.findOrCreate(user).id()));
    }


    /**
     * 그 카드의 일을 탭에서 숨긴다. 그 일의 멈춤 열쇠마다 숨김을 적는다. 지금 하다 만 일에 그 열쇠가 없으면(남의 열쇠, 이미 풀린 일) 아무것도 하지 않는다. 대화의
     * 카드와 할 일 보드는 그대로다.
     *
     * @param requestKey 재전송을 한 사건으로 합치는 열쇠. 없으면 null
     */
    public void hide(CurrentUser user, String key, String requestKey) {
        if (requestKey != null && (requestKey.isBlank() || requestKey.length() > REQUEST_KEY_MAX)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "requestKey must be 1 to 100 characters");
        }
        Instant now = clock.instant();
        workOf(user, now, key).ifPresent(stop -> locked(user.id(),
            () -> ledger.hide(user.id(), stop.keys(), stop.lead(), stop.conversationId(), requestKey)));
    }


    /** 그 대표 멈춤 열쇠로 숨긴 일을 되돌린다. 요청자가 숨긴 것만 되돌리고, 없으면 아무것도 하지 않는다. */
    public void restore(CurrentUser user, String key) {
        locked(user.id(), () -> ledger.restoreHidden(user.id(), key));
    }


    /** 대기 줄의 탭 이어 하기 글을 취소하면 그 일의 「다시 시킴」 을 풀어 다시 누를 수 있게 한다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        if (event.resume().briefing()) {
            return;
        }
        try {
            locked(event.userId(), () -> ledger.restoreResumed(event.userId(), event.resume().catalog().stops()));
        } catch (RuntimeException ex) {
            log.warn("취소한 탭 이어 하기 글의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    /** 지금 하다 만 일 가운데 그 멈춤 열쇠가 든 일이다. 멈춘 자리를 읽지 않아 CDP 를 부르지 않는다. */
    private Optional<Stop> workOf(CurrentUser user, Instant now, String key) {
        return stops.collectOpen(user, now, WINDOW, filter(user.id(), now), false).stream()
            .filter(stop -> stop.keys().contains(key))
            .findFirst();
    }


    /** 사용자 줄을 잠근 새 트랜잭션에서 적는다(rule-68). */
    private void locked(Long userId, Runnable write) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            users.findByIdForUpdate(userId);
            write.run();
        });
    }


    /**
     * 모을 때 빼고 넣을 멈춤이다. 빼는 것은 탭에서 숨기거나 다시 시킨 멈춤과 최근 브리핑 항목 가운데 다시 시킨 것의 멈춤이다. 넣는 것은 탭이 놓은 멈춤과, 최근 브리핑
     * 항목 가운데 다시 시키지 못한 것의 놓은 멈춤이다. 브리핑이 놓은 열쇠의 놓은 시각은 그 넘기기가 닫힌 시각이다.
     */
    private OpenFilter filter(Long userId, Instant now) {
        Set<String> hidden = new HashSet<>(ledger.dismissed(userId));
        Map<String, Instant> released = new HashMap<>(ledger.released(userId, now.minus(MARKS)));
        Set<String> briefingReleased = new HashSet<>();
        for (ResumeItems items : checks.findResumeItemsSince(userId, now.minus(MARKS))) {
            for (ResumeItems.Item item : items.items()) {
                if (item.resumedAt() != null) {
                    hidden.addAll(item.stops());
                } else {
                    briefingReleased.addAll(item.released());
                }
            }
        }
        List<UUID> ids = briefingReleased.stream().filter(key -> key.startsWith(ACTION))
            .map(key -> UUID.fromString(key.substring(ACTION.length()))).toList();
        for (StopActionState state : works.states(userId, ids)) {
            if (state.handoffClosedAt() != null) {
                released.putIfAbsent(ACTION + state.publicId(), state.handoffClosedAt());
            }
        }
        return new OpenFilter(hidden, released);
    }


    /** 요청자의 기록에서 그 멈춤 열쇠의 대화다. 지웠거나 남의 것이거나 없으면 비어 있다. */
    private Optional<Long> conversationOf(CurrentUser user, String key) {
        Long conversationId = null;
        try {
            if (key.startsWith(ACTION)) {
                conversationId = works.states(user.id(), List.of(UUID.fromString(key.substring(ACTION.length())))).stream()
                    .map(StopActionState::conversationId).findFirst().orElse(null);
            } else if (key.startsWith(ASK)) {
                conversationId = messages.findById(Long.valueOf(key.substring(ASK.length()))).map(message -> message.conversationId()).orElse(null);
            } else if (key.startsWith(QUESTION)) {
                conversationId = executions.findById(Long.valueOf(key.substring(QUESTION.length())))
                    .filter(run -> Objects.equals(run.userId(), user.id()))
                    .map(run -> run.conversationId()).orElse(null);
            }
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        Long found = conversationId;
        return found == null || !conversations.activeOf(user, List.of(found)).containsKey(found) ? Optional.empty() : Optional.of(found);
    }


    /**
     * 탭 카드의 표시다. 그 일의 멈춤 열쇠마다 판단 피드백 사건으로 적는다. 이미 다시 시켰는지는 탭의 「다시 시킴」 과 최근 브리핑 항목의 {@code resumedAt} 으로 본다.
     * 다시 시킬 멈춤으로 셀 놓은 열쇠는 탭이 놓은 것과 브리핑이 놓은 것이다.
     */
    private final class CatalogMarks implements ResumeMarks {

        private final Long userId;
        private final Stop stop;
        private final Long roomId;
        private final ResumeItems.Item item;


        CatalogMarks(Long userId, Stop stop, Long roomId) {
            this.userId = userId;
            this.stop = stop;
            this.roomId = roomId;
            this.item = current();
        }


        @Override
        public ResumeItems.Item item() {
            return item;
        }


        @Override
        public boolean resumed(ResumeItems.Item work) {
            if (!ledger.resumedStops(userId, work.stops()).isEmpty()) {
                return true;
            }
            return checks.findResumeItemsSince(userId, clock.instant().minus(MARKS)).stream()
                .flatMap(items -> items.items().stream())
                .filter(briefing -> briefing.resumedAt() != null)
                .anyMatch(briefing -> briefing.stops().stream().anyMatch(work.stops()::contains));
        }


        @Override
        public Optional<ResumeItems.Item> lockedItem() {
            return Optional.of(current());
        }


        @Override
        public void mark(ResumeItems.Item work, Instant now) {
            ledger.resume(userId, work.stops(), work.lead(), work.conversationId());
        }


        @Override
        public void settle(List<String> released, boolean clear) {
            ledger.release(userId, released, stop.conversationId());
            if (clear) {
                ledger.restoreResumed(userId, stop.keys());
            }
        }


        @Override
        public ResumeMarks reload() {
            return new CatalogMarks(userId, stop, roomId);
        }


        @Override
        public Long conversationId() {
            return roomId;
        }


        @Override
        public ResumeRef ref() {
            return ResumeRef.catalog(stop.lead(), stop.keys());
        }


        /** 지금 놓은 열쇠를 반영한 일이다. */
        private ResumeItems.Item current() {
            Set<String> released = filter(userId, clock.instant()).released().keySet();
            return new ResumeItems.Item(stop.lead(), stop.keys(), stop.lead(), stop.conversationId(), stop.work(), stop.stoppedAt(), null,
                stop.keys().stream().filter(released::contains).toList());
        }
    }
}
