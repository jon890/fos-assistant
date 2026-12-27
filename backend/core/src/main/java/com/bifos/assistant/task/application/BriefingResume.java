package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeFound;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.dto.ResumeVerdict;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.application.port.ResumeMarks;
import com.bifos.assistant.task.application.port.TabResumes;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브리핑 답의 [이어 하기] 다(docs/features/proactive/resume-yesterday/design.md 의 「이어 하기 API(PR2)」, 「다시 시키기(PR2)」, 「실패와 일관성」).
 *
 * <p>판정은 잠금 밖에서 한다(CDP 를 부를 수 있다). 다시 시킬 때만 요청자의 사용자 줄과 브리핑 줄을 차례로 잠그고 다시 판정해 표시({@code resumedAt},
 * {@code released})를 전용 update 로 적고 바로 커밋한다(rule-68). 누른 표시를 적는 곳은 포트 {@link ResumeMarks} 로 빼 할 일 보드 대기 카드의 [이어 하기] 도
 * 같은 흐름을 쓴다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」). 같은 항목을 두 번 눌러도 잠금 안에서 표시를 본 두 번째 요청은 다시 시키지 않는다. 넘기기 닫기와 대기 줄 넣기는
 * 커밋 뒤에 한다. 닫거나 그만두는 데 성공한 멈춤의 열쇠만 성공한 뒤 같은 방식으로 {@code released} 에 적는다. 넣기 전에 실패하거나 대기 글을 취소하면 표시를
 * 비워 다시 누를 수 있게 한다. 놓은 열쇠는 남긴다.
 *
 * <p>다시 시키는 글에는 모델이 쓴 값(브리핑 항목 이름, 일과 카드 이름표)을 넣지 않는다. 사람이 쓴 질문의 첫 줄, 정해 둔 종류 이름, 사이트와 플러그인 선언
 * 이름만 넣는다(설계 DECISION12). 모델이 쓴 값은 turn 입력의 「멈춘 일 기록」 구역(설계 「멈춘 일 기록 구역」)에 바깥 자료로 넣는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BriefingResume {

    static final String FAILED_NOTICE = "멈춘 일을 이어 가지 못했어요. 다시 눌러 주세요";
    private static final int NAME_LIMIT = 30;
    private static final String ASK = "ask:";

    private final BriefingResumeJudge judge;
    private final ProactiveCheckRepository checks;
    private final StoppedWorkReads works;
    private final StoppedWorkRelease releases;
    private final PendingMessageService pending;
    private final ConversationNotices notices;
    private final AnswerTexts texts;
    private final ChatMessageRepository messages;
    private final AppUserRepository users;
    private final TabResumes tabResumes;
    private final BriefingWebReads webReads;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;


    /**
     * 그 브리핑 답의 그 항목을 이어 한다.
     *
     * @throws ApiException 요청자의 브리핑 답 항목이 아니면 {@code CONVERSATION_NOT_FOUND}, 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}, 넣기
     * 전에 실패하면 {@code INTERNAL_ERROR}
     */
    public ResumeAnswer resume(CurrentUser user, Long messageId, String itemId) {
        ResumeFound found = judge.find(user, messageId, itemId);
        if (found.item().web() != null) {
            return resumeWeb(user, found);
        }
        return resume(user, new BriefingMarks(user, found));
    }


    /**
     * 로그인이 풀려 읽지 못한 웹 서비스의 줄을 이어 한다(docs/features/proactive/briefing-personalization/design.md 의 「로그인 줄과 이어 하기(PR3)」). 멈춘 일과 같은
     * 잠금 순서로 표시를 적고, 기본 대화의 대기 줄에 그 서비스를 로그인하고 다시 읽으라는 글을 넣는다. 그 글의 turn 은 브라우저 범위가 그 서비스 하나다.
     */
    private ResumeAnswer resumeWeb(CurrentUser user, ResumeFound found) {
        ResumeAnswer refused = webRefusal(user, found.item());
        if (refused != null) {
            return refused;
        }
        String name = webReads.service(user.id(), found.item().web()).map(BriefingWebService::name).orElseThrow(BriefingResume::notFound);
        BriefingMarks marks = new BriefingMarks(user, found);
        Instant now = clock.instant();
        ResumeAnswer taken = transaction().execute(status -> {
            users.findByIdForUpdate(user.id());
            ResumeItems.Item item = marks.lockedItem().orElseThrow(BriefingResume::notFound);
            ResumeAnswer again = webRefusal(user, item);
            if (again == null) {
                marks.mark(item, now);
            }
            return again;
        });
        if (taken != null) {
            return taken;
        }
        try {
            PendingQueue queue = pending.enqueueResume(user, marks.conversationId(), name + " 로그인하고 다시 읽어 줘", marks.ref());
            return new ResumeAnswer(ResumeOutcome.RESUMED, null, queue);
        } catch (ApiException ex) {
            settle(user.id(), marks, List.of(), true);
            if (ex.code() == ErrorCode.PENDING_QUEUE_FULL) {
                throw ex;
            }
            throw failed(marks, ex);
        } catch (RuntimeException ex) {
            settle(user.id(), marks, List.of(), true);
            throw failed(marks, ex);
        }
    }


    /** 웹 항목을 다시 시키지 않는 답이다. 다시 시킬 수 있으면 null 이다. */
    private ResumeAnswer webRefusal(CurrentUser user, ResumeItems.Item item) {
        if (item.resumedAt() != null) {
            return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
        }
        Optional<BriefingWebService> service = webReads.service(user.id(), item.web()).filter(BriefingWebService::enabled);
        // 오래된 브리핑 답의 줄은 받지 않는다. 읽기 turn 의 범위를 찾는 폭 밖이면 그 turn 이 읽기 전용 경계 없이 돈다
        boolean old = item.stoppedAt() == null || item.stoppedAt().isBefore(clock.instant().minus(BriefingWebReads.RESUME_AGE));
        if (service.isEmpty() || old) {
            // 그사이 지웠거나 껐다
            return ResumeAnswer.of(ResumeOutcome.STOPPED);
        }
        // 그사이 읽었으면 로그인 필요 표시가 꺼져 있다
        return service.get().loginRequired() ? null : ResumeAnswer.of(ResumeOutcome.FINISHED);
    }


    /**
     * 그 표시 저장소의 일을 이어 한다. 할 일 보드 대기 카드의 [이어 하기] 도 이 흐름을 쓴다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」).
     *
     * @throws ApiException 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}, 넣기 전에 실패하면 {@code INTERNAL_ERROR}
     */
    public ResumeAnswer resume(CurrentUser user, ResumeMarks marks) {
        return attempt(user, marks, true);
    }


    /** 한 번 이어 한다. 놓으려던 넘기기가 그사이 닫혔으면 표시를 비우고 {@code retry} 일 때 한 번만 처음부터 다시 판정한다. */
    private ResumeAnswer attempt(CurrentUser user, ResumeMarks marks, boolean retry) {
        ResumeItems.Item item = marks.item();
        if (marks.resumed(item)) {
            return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
        }
        Instant now = clock.instant();
        Set<String> unresumable = judge.unresumable(user, item);
        ResumeVerdict verdict = judge.judgeStored(user, item, now, unresumable);
        if (!verdict.resends()) {
            return ResumeAnswer.of(verdict);
        }
        // 멈춘 자리 글은 넘기기가 열려 있을 때만 사이트 이름을 붙이므로 닫기 전에 만든다
        String text = text(item, verdict, now);
        List<String> closing = openHandoffs(user, verdict.resend());
        ResumeAnswer refused = mark(user, marks, now, unresumable);
        if (refused != null) {
            return refused;
        }
        List<String> released = new ArrayList<>();
        try {
            for (String key : closing) {
                StopReleaseResult result = releases.release(user, actionId(key));
                if (result == StopReleaseResult.APPROVED_RUNNING) {
                    settle(user.id(), marks, released, true);
                    return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
                }
                if (result == StopReleaseResult.ALREADY_CLOSED) {
                    // 다른 곳에서 닫았다. 이 요청이 놓은 것이 아니므로 적지 않고 닫힌 까닭으로 다시 판정한다
                    settle(user.id(), marks, released, true);
                    return retry ? attempt(user, marks.reload(), false) : ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
                }
                released.add(key);
            }
            settle(user.id(), marks, released, false);
            // 대기 줄은 글을 넣은 뒤의 실패를 이어 하기 글에 대해 삼킨다. 여기서 나는 예외는 넣기 전의 실패다
            PendingQueue queue = pending.enqueueResume(user, marks.conversationId(), text, marks.ref());
            return new ResumeAnswer(ResumeOutcome.RESUMED, null, queue);
        } catch (ApiException ex) {
            settle(user.id(), marks, released, true);
            if (ex.code() == ErrorCode.PENDING_QUEUE_FULL) {
                throw ex;
            }
            throw failed(marks, ex);
        } catch (RuntimeException ex) {
            settle(user.id(), marks, released, true);
            throw failed(marks, ex);
        }
    }


    /** 대기 줄의 브리핑 이어 하기 글을 취소하면 그 항목의 표시를 비운다. 탭 글은 탭이 받는다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        if (!event.resume().briefing()) {
            return;
        }
        try {
            judge.checkIdOf(event.userId(), event.resume().messageId())
                .ifPresent(checkId -> settle(event.userId(), new BriefingMarks(event.userId(), checkId, event.resume().itemId()), List.of(), true));
        } catch (RuntimeException ex) {
            log.warn("취소한 이어 하기 글의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 놓기에 성공한 멈춤의 열쇠를 적고, {@code clear} 면 다시 시킨 표시를 비운다. 사용자 줄을 먼저 잠근 새 트랜잭션에서 적는다. 놓지 못한 열쇠는 적지 않으므로 다시
     * 누르면 그 넘기기를 다시 닫으려 한다. 실패하면 로그만 남긴다.
     */
    public void settle(Long userId, ResumeMarks marks, List<String> released, boolean clear) {
        try {
            transaction().executeWithoutResult(status -> {
                users.findByIdForUpdate(userId);
                marks.settle(released, clear);
            });
        } catch (RuntimeException ex) {
            log.warn("이어 하기 표시를 적지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    /**
     * 사용자 줄을 먼저 잠그고 다시 판정해 표시를 적은 뒤 커밋한다. 이미 눌렀거나 그사이 풀렸거나 살아 있는 카드가 생겼으면 그 답을 돌려주고 적지 않는다. 적었으면
     * null 이다. 브리핑과 탭이 같은 사용자 줄을 먼저 잡아 두 곳에서 같은 일을 함께 눌러도 한쪽이 다른 쪽의 표시를 본다(rule-68).
     */
    private ResumeAnswer mark(CurrentUser user, ResumeMarks marks, Instant now, Set<String> unresumable) {
        return transaction().execute(status -> {
            users.findByIdForUpdate(user.id());
            ResumeItems.Item item = marks.lockedItem().orElseThrow(BriefingResume::notFound);
            if (marks.resumed(item)) {
                return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
            }
            ResumeVerdict again = judge.judgeStored(user, item, now, unresumable);
            if (!again.resends()) {
                return ResumeAnswer.of(again);
            }
            marks.mark(item, now);
            return null;
        });
    }


    /** 다시 시킬 멈춤 가운데 아직 열린 넘기기다. 다시 시키기 전에 닫거나 그 하위 작업을 그만둔다. 앞서 놓은 열쇠라도 열려 있으면 다시 닫는다. */
    private List<String> openHandoffs(CurrentUser user, List<String> resend) {
        Set<UUID> open = works.states(user.id(), BriefingResumeJudge.actionIds(resend)).stream()
            .filter(state -> state.need() != null && state.handoffClosedAt() == null)
            .map(StopActionState::publicId)
            .collect(Collectors.toSet());
        return resend.stream().filter(key -> key.startsWith(BriefingResumeJudge.ACTION) && open.contains(actionId(key))).toList();
    }


    /**
     * 다시 시키는 글이다. {@code <날> "<내 질문 이름>" 하다 <멈춘 자리>에서 멈춘 일 이어서 해 줘}. 질문 이름이 없으면 그 부분을 뺀다. 멈춘 자리는 다시 시킬
     * 첫 멈춤의 자리다.
     */
    private String text(ResumeItems.Item item, ResumeVerdict verdict, Instant now) {
        String day = day(item.stoppedAt(), now);
        String place = place(verdict.resend().getFirst());
        String name = name(verdict.named());
        return name == null ? day + " " + place + "에서 멈춘 일 이어서 해 줘" : day + " \"" + name + "\" 하다 " + place + "에서 멈춘 일 이어서 해 줘";
    }


    private String day(Instant stoppedAt, Instant now) {
        LocalDate stopped = stoppedAt.atZone(serviceTime.zone()).toLocalDate();
        long days = ChronoUnit.DAYS.between(stopped, now.atZone(serviceTime.zone()).toLocalDate());
        if (days <= 0) {
            return "오늘";
        }
        if (days == 1) {
            return "어제";
        }
        return days == 2 ? "그저께" : stopped.getMonthValue() + "월 " + stopped.getDayOfMonth() + "일에";
    }


    private String place(String key) {
        if (key.startsWith(BriefingResumeJudge.ACTION)) {
            return works.modelPlace(actionId(key)).filter(text -> !text.isBlank()).orElse("카드");
        }
        return key.startsWith(ASK) ? "선택 카드" : "맡은 에이전트의 질문";
    }


    /** 내 질문의 첫 줄이다. 그 질문이 [이어 하기] 로 보낸 글이면 이름이 겹치지 않게 뺀다. */
    private String name(Revisit named) {
        if (named == null || named.questionConversationId() == null) {
            return null;
        }
        boolean resent = messages.findById(named.questionMessageId())
            .map(ChatMessage::sentParts)
            .filter(parts -> parts.resumes().stream().anyMatch(ref -> ref.followUp() == null))
            .isPresent();
        if (resent) {
            return null;
        }
        String text = texts.ofMessages(named.questionConversationId(), List.of(named.questionMessageId())).get(named.questionMessageId());
        return BriefingStopTypes.firstLine(text, NAME_LIMIT);
    }


    /** 넣기 전에 실패했다. 기본 대화에 다시 눌러 달라는 알림 줄을 남긴다. */
    private ApiException failed(ResumeMarks marks, RuntimeException cause) {
        log.warn("멈춘 일을 다시 시키지 못했다 conversationId={} kind={}", marks.conversationId(), cause.getClass().getSimpleName());
        try {
            notices.post(marks.conversationId(), FAILED_NOTICE);
        } catch (RuntimeException ex) {
            log.warn("이어 하기 실패 알림 줄을 남기지 못했다 conversationId={} kind={}", marks.conversationId(), ex.getClass().getSimpleName());
        }
        return new ApiException(ErrorCode.INTERNAL_ERROR, "could not resume the stopped work");
    }


    /**
     * 브리핑 답 항목의 표시다. 브리핑 줄의 {@code resume_items} 에 {@code resumedAt} 과 {@code released} 를 전용 update 로 적는다. 사용자 줄 다음에 브리핑 줄을
     * 잠근다. 탭에서 다시 시킨 멈춤이 든 항목도 이미 다시 시킨 것으로 본다.
     */
    private final class BriefingMarks implements ResumeMarks {

        private final CurrentUser user;
        private final Long userId;
        private final Long checkId;
        private final String itemId;
        private final ResumeFound found;
        private ProactiveCheck locked;


        BriefingMarks(CurrentUser user, ResumeFound found) {
            this.user = user;
            this.userId = user.id();
            this.checkId = found.checkId();
            this.itemId = found.item().id();
            this.found = found;
        }


        /** 취소 사건처럼 찾은 답 없이 표시만 비울 때다. */
        BriefingMarks(Long userId, Long checkId, String itemId) {
            this.user = null;
            this.userId = userId;
            this.checkId = checkId;
            this.itemId = itemId;
            this.found = null;
        }


        @Override
        public ResumeItems.Item item() {
            return found.item();
        }


        @Override
        public boolean resumed(ResumeItems.Item item) {
            return item.resumedAt() != null || !tabResumes.resumedStops(userId, item.stops()).isEmpty();
        }


        @Override
        public Optional<ResumeItems.Item> lockedItem() {
            locked = checks.findLockedById(checkId).orElse(null);
            return locked == null || locked.resumeItems() == null ? Optional.empty() : locked.resumeItems().item(itemId);
        }


        @Override
        public void mark(ResumeItems.Item item, Instant now) {
            checks.recordResumeItems(locked.id(), locked.resumeItems().withItem(item.id(), it -> it.resumed(now, List.of())));
        }


        @Override
        public void settle(List<String> released, boolean clear) {
            checks.findLockedById(checkId)
                .filter(check -> check.resumeItems() != null)
                .ifPresent(check -> checks.recordResumeItems(check.id(),
                    check.resumeItems().withItem(itemId, it -> it.resumed(clear ? null : it.resumedAt(), released))));
        }


        @Override
        public ResumeMarks reload() {
            return new BriefingMarks(user, judge.find(user, found.answerMessageId(), itemId));
        }


        @Override
        public Long conversationId() {
            return found.conversationId();
        }


        @Override
        public ResumeRef ref() {
            return new ResumeRef(found.answerMessageId(), itemId);
        }
    }


    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }


    private static UUID actionId(String key) {
        return UUID.fromString(key.substring(BriefingResumeJudge.ACTION.length()));
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
