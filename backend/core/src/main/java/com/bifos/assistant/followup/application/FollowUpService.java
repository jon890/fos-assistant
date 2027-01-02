package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.dto.FollowUpClosed;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpProposalOutcome;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.followup.application.dto.SuggestionOutcome;
import com.bifos.assistant.followup.application.dto.ProposalHome;
import com.bifos.assistant.followup.application.dto.PaymentFollowUpReadiness;
import com.bifos.assistant.followup.application.dto.PaymentTodoReadiness;
import com.bifos.assistant.followup.application.port.PaymentTodoStates;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 할 일을 더하고 받아들이고 고치고 끝낸다. 뜻과 전이는 {@code docs/features/proactive/attention/README.md} 가 갖는다(ADR-073).
 *
 * <p>쓰는 메서드에 {@code @Transactional} 을 붙이지 않는다. 같은 제목이 동시에 열려 유일 제약에 걸리면 그 예외를 트랜잭션 밖에서 잡아
 * 다시 읽어야 하는데, 메서드 트랜잭션 안에서 잡으면 트랜잭션이 rollback-only 로 남아 커밋할 때 실패한다.
 *
 * <p>제목은 로그에 남기지 않는다. 로그에는 사용자 번호, 할 일 번호, 동작만 적는다.
 */
@Slf4j
@Service
public class FollowUpService {

    /** {@code follow_up.title} 의 칸 길이다. 앞뒤 공백을 지운 글자 수로 센다. */
    public static final int TITLE_MAX = 200;

    /** 같은 대화에서 거절한 제목을 다시 받지 않는 기간이다. */
    static final Duration REJECTED_COOLDOWN = Duration.ofDays(30);

    /** 비서가 스스로 낸 제안을 받을 때 보는, 한 대화에 받아들이기를 기다리는 제안의 상한이다. 살펴보기 제안은 따로 센다. */
    static final int MAX_OPEN_PROPOSALS_PER_CONVERSATION = 3;

    /** 한 실행이 제안할 수 있는 줄의 상한이다. */
    static final int MAX_PROPOSALS_PER_EXECUTION = 2;

    private static final Set<FollowUpStatus> LISTED = Set.of(FollowUpStatus.PROPOSED, FollowUpStatus.OPEN);

    private final FollowUpRepository followUps;
    private final ConversationAccess conversations;
    private final ConversationPublicIdLookup conversationIds;
    private final DecisionFeedbackRecorder feedback;
    private final FollowUpSuggestions suggestions;
    private final ProposalHomes homes;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    /** 결제 할 일의 "지금 하기" 를 읽는 포트다. 구현이 없는 검사 문맥에서는 비어 있다. */
    private final ObjectProvider<PaymentTodoStates> paymentStates;
    private final FollowUpStartDetails startDetails;
    private final AppUserRepository users;


    // 생성자를 직접 쓴다. 저장만 감싸는 트랜잭션을 여기서 만든다.
    public FollowUpService(
        FollowUpRepository followUps,
        ConversationAccess conversations,
        ConversationPublicIdLookup conversationIds,
        DecisionFeedbackRecorder feedback,
        FollowUpSuggestions suggestions,
        ProposalHomes homes,
        PlatformTransactionManager transactionManager,
        Clock clock,
        ApplicationEventPublisher events,
        ObjectProvider<PaymentTodoStates> paymentStates,
        FollowUpStartDetails startDetails,
        AppUserRepository users) {
        this.followUps = followUps;
        this.conversations = conversations;
        this.conversationIds = conversationIds;
        this.feedback = feedback;
        this.suggestions = suggestions;
        this.homes = homes;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.events = events;
        this.paymentStates = paymentStates;
        this.startDetails = startDetails;
        this.users = users;
    }


    /**
     * 같은 할 일인지 가르는 열쇠다. NFC 로 맞추고, 앞뒤 공백을 지우고, 연속 공백을 하나로 줄이고, 소문자로 바꾼 글의 SHA-256
     * 16진수다. 사람이 더하는 경로와 에이전트가 제안하는 경로가 모두 이 함수를 쓴다.
     */
    public static String titleKey(String title) {
        String normalized = Normalizer.normalize(title, Normalizer.Form.NFC)
            .strip()
            .replaceAll("\\s+", " ")
            .toLowerCase(Locale.ROOT);
        return Sha256.hex(normalized);
    }


    /** 끝나지 않은 할 일을 만든 순서로 낸다. */
    @Transactional(readOnly = true)
    public List<FollowUpSnapshot> list(CurrentUser user) {
        return openAndProposedOf(user.id());
    }


    /**
     * 그 사용자의 {@code PROPOSED} 와 {@code OPEN} 을 만든 순서로 낸다. 연결한 대화를 지웠으면 그 줄의
     * 공개 식별자는 null 이다.
     */
    @Transactional(readOnly = true)
    public List<FollowUpSnapshot> openAndProposedOf(Long userId) {
        Instant now = clock.instant();
        return snapshots(followUps.findByUserIdAndStatusInOrderByIdAsc(userId, LISTED).stream()
            .filter(row -> !row.expiredAt(now))
            .toList());
    }


    /**
     * 사람이 직접 더한다. 바로 {@code OPEN} 이다.
     *
     * <p>같은 제목의 열린 줄이 있으면 새 줄을 만들지 않는다. 그 줄이 {@code PROPOSED} 면 받아들인 것으로 보고 {@code OPEN} 으로
     * 바꾼다. 같은 제목이 동시에 들어오면 유일 제약이 하나만 남기고, 진 쪽은 트랜잭션 밖에서 다시 읽어 그 줄을 돌려준다.
     */
    public FollowUpSnapshot create(CurrentUser user, NewFollowUp input) {
        String title = requireTitle(input.title());
        String key = titleKey(title);
        Long conversationId = input.conversationId() == null ? null : conversations.requireOwnId(user, input.conversationId());
        Instant now = clock.instant();
        Created result;
        try {
            result = transactions.execute(status -> openTitle(user, key, now)
                .orElseGet(() -> new Created(
                    followUps.saveAndFlush(FollowUp.opened(
                        user.id(), conversationId, title, key, input.dueAt(), input.waiting(), now)),
                    "created")));
        } catch (DataIntegrityViolationException ex) {
            // 같은 제목이 동시에 열렸다. 먼저 저장된 줄을 돌려준다.
            result = transactions.execute(status -> openTitle(user, key, now).orElseThrow(() -> ex));
        }
        log.info(
            "follow-up {} userId={} followUpId={}",
            result.action(),
            user.id(),
            result.followUp().publicId());
        return snapshot(result.followUp());
    }


    /**
     * 에이전트가 대화 중에 할 일을 제안한다. 새 줄은 {@code PROPOSED} 다. 규칙은 {@code docs/features/proactive/attention/flow.md} 의 「제안 억제」
     * 가 갖는다.
     *
     * <p>비서가 스스로 낸 제안은 세는 것과 저장하는 것 사이에 잠금을 두지 않는다. 같은 대화에서 나란히 제안하면 상한을 조금 넘을 수 있다. 같은 제목이 동시에
     * 들어오면 유일 제약이 하나만 남기고, 진 쪽은 트랜잭션 밖에서 잡아 다시 읽은 뒤 {@code DUPLICATE} 로 답한다. MySQL 이 동시 삽입을
     * 교착으로 끊은 경우도 같다.
     *
     * @param owner origin 실행의 사용자
     * @param conversationId origin 실행의 대화 번호
     * @param executionId 제안한 origin 실행의 번호
     * @param dueAt 기한. 없으면 null
     * @param text 비서가 스스로 낸 제안의 카드 글과 시작 글. 부르는 쪽이 {@link ProposalText#problem} 을 확인했다
     */
    public FollowUpProposalOutcome propose(
        CurrentUser owner, Long conversationId, Long executionId, String title, Instant dueAt, boolean waiting, ProposalText text) {
        return propose(owner, conversationId, executionId, title, dueAt, waiting, text, false);
    }


    /**
     * 사용자가 직접 시켰지만 바로 챙기는 상태로 만들 수 없는 할 일을 제안 카드로 남긴다. 대화의 제안 상한과 거절한 제목의 쉬는 기간을 보지 않는다. 한 실행의 상한은
     * {@link #propose} 와 같이 지켜, 바깥 글에 속은 모델이 시켰다고 해도 카드 몇 장에서 끝난다. 살펴보기 실행에는 시킨 사람이 없으므로 {@link #propose} 와 같다.
     * 카드 글과 시작 글이 없어 그 카드는 받아들이기와 거절을 그대로 쓴다.
     */
    public FollowUpProposalOutcome proposeRequested(
        CurrentUser owner, Long conversationId, Long executionId, String title, Instant dueAt, boolean waiting) {
        return propose(owner, conversationId, executionId, title, dueAt, waiting, null, true);
    }


    private FollowUpProposalOutcome propose(
        CurrentUser owner, Long conversationId, Long executionId, String title, Instant dueAt, boolean waiting, ProposalText text,
        boolean requested) {
        String stripped = requireTitle(title);
        String key = titleKey(stripped);
        Instant now = clock.instant();
        ProposalHome home = homes.of(owner.id(), conversationId, executionId)
            .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "this user has no primary assistant"));
        boolean askedByUser = requested && !home.fromCheck();
        FollowUpProposalOutcome outcome;
        try {
            outcome = transactions.execute(status -> {
                if (askedByUser) {
                    // 대화의 상한이 없으므로 사용자 줄을 잠가 한 실행의 상한을 나란한 호출에서도 지킨다.
                    users.findByIdForUpdate(owner.id());
                }
                homes.requireOwn(owner, home);
                if (homes.titleTaken(owner.id(), key, now)) {
                    return FollowUpProposalOutcome.DUPLICATE;
                }
                if (!askedByUser && homes.declinedBefore(owner.id(), home, key, now.minus(REJECTED_COOLDOWN))) {
                    return FollowUpProposalOutcome.DECLINED_BEFORE;
                }
                if (!askedByUser && homes.openCount(owner.id(), home, now) >= MAX_OPEN_PROPOSALS_PER_CONVERSATION) {
                    return FollowUpProposalOutcome.TOO_MANY_PROPOSALS;
                }
                if (followUps.countByProposedByExecutionId(executionId) >= MAX_PROPOSALS_PER_EXECUTION) {
                    return FollowUpProposalOutcome.TOO_MANY_IN_RUN;
                }
                FollowUp saved = followUps.saveAndFlush(
                    FollowUp.proposed(owner.id(), home.conversationId(), executionId, stripped, key, dueAt, waiting, now));
                if (text != null) {
                    startDetails.write(saved, StartDetail.of(text));
                }
                feedback.record(feedbackOf(saved, FeedbackEventType.SURFACED, FeedbackActor.AGENT, now));
                return FollowUpProposalOutcome.CREATED;
            });
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
            // 같은 제목이 동시에 열려 유일 제약에 걸렸거나, MySQL 이 같은 유일 키의 동시 삽입을 교착으로 끊었다.
            // 먼저 저장된 줄이 있을 때만 같은 할 일로 답한다. 없으면 다른 까닭의 저장 실패라 그대로 던진다.
            boolean saved = Boolean.TRUE.equals(transactions.execute(status -> followUps
                .findByUserIdAndTitleKeyAndOpenMarker(owner.id(), key, FollowUp.OPEN_MARKER)
                // 되돌린 트랜잭션이 뺐던 만료된 제안이 되살아난다. 화면에 없는 줄이라 같은 할 일로 답하지 않는다.
                .filter(row -> !row.expiredAt(now))
                .isPresent()));
            if (!saved) {
                throw ex;
            }
            outcome = FollowUpProposalOutcome.DUPLICATE;
        }
        log.info("follow-up proposal userId={} executionId={} outcome={}", owner.id(), executionId, outcome);
        return outcome;
    }


    /**
     * 먼저 살펴보기의 결과 블록이 낸 제안 항목을 할 일의 {@code PROPOSED} 줄로 저장한다. 규칙은 {@link FollowUpSuggestions} 가 갖는다.
     *
     * @param executionId 제안을 낸 살펴보기 실행의 번호
     * @return 항목 순서대로의 결과
     */
    public List<SuggestionOutcome> proposeSuggestion(Long executionId, List<SuggestedItem> items) {
        return suggestions.propose(executionId, items);
    }


    /**
     * 끝나지 않은 줄의 제목, 기한, 기다리는 중을 고친다. 바꾼 제목이 같은 사용자의 다른 열린 줄과 같으면 409 다.
     */
    public FollowUpSnapshot update(CurrentUser user, UUID id, FollowUpPatch patch) {
        String newTitle = patch.title() == null ? null : requireTitle(patch.title());
        Instant now = clock.instant();
        FollowUp saved;
        try {
            saved = transactions.execute(status -> {
                FollowUp followUp = requireOwn(user, id);
                if (!followUp.status().open() || followUp.expiredAt(now)) {
                    throw notInState();
                }
                String title = newTitle == null ? followUp.title() : newTitle;
                String key = newTitle == null ? followUp.titleKey() : titleKey(newTitle);
                if (!key.equals(followUp.titleKey())) {
                    followUps
                        .findByUserIdAndTitleKeyAndOpenMarker(user.id(), key, FollowUp.OPEN_MARKER)
                        .filter(other -> !other.id().equals(followUp.id()))
                        .ifPresent(other -> {
                            throw sameTitleOpen();
                        });
                }
                Instant dueAt = patch.dueAtPresent() ? patch.dueAt() : followUp.dueAt();
                boolean waiting = patch.waiting() == null ? followUp.waiting() : patch.waiting();
                List<String> changed = changedFields(followUp, key, dueAt, waiting);
                followUp.revise(title, key, dueAt, waiting, now);
                // 제목이나 기한을 내는 수정 요청마다 앞선 완료 권한을 거둔다. 진행 상태와 중복 시작 방지는 그대로 둔다.
                if (followUp.paymentActionId() == null && (newTitle != null || patch.dueAtPresent())) {
                    startDetails.read(followUp).filter(detail -> detail.started() != null)
                        .ifPresent(detail -> startDetails.write(followUp, detail.requireCompletionConfirmation()));
                }
                FollowUp revised = followUps.saveAndFlush(followUp);
                if (revised.proposedByAgent() && !changed.isEmpty()) {
                    feedback.record(feedbackOf(revised, FeedbackEventType.EDITED, FeedbackActor.USER, now)
                        .changed(changed));
                }
                return revised;
            });
        } catch (DataIntegrityViolationException ex) {
            // 고치는 사이에 같은 제목의 줄이 열렸다.
            throw new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "another open follow-up has this title", ex);
        }
        log.info("follow-up updated userId={} followUpId={}", user.id(), saved.publicId());
        return snapshot(saved);
    }


    /** 제안을 받아들인다. {@code PROPOSED} 만 받는다. */
    public FollowUpSnapshot accept(CurrentUser user, UUID id) {
        return transition(user, id, "accepted", FollowUpStatus.PROPOSED, FollowUp::accept, FeedbackEventType.ACCEPTED);
    }


    /**
     * 그 사용자의 한 대화에서 생긴 할 일을 지운다. 평가 전용 사용자의 평가 문항이 만든 것을 지울 때 쓴다(docs/features/admin/agent-quality/design.md 의
     * 「비우기」). 다른 대화와 다른 사용자의 줄은 건드리지 않는다.
     *
     * @return 지운 줄 수
     */
    @Transactional
    public int deleteForConversation(CurrentUser user, Long conversationId) {
        return followUps.deleteByUserIdAndConversationId(user.id(), conversationId);
    }


    /**
     * 며칠 전에 남겨 이미 끝냈거나 그만둔 할 일을 만든다. 평가 문항의 준비({@code setup.followUps})만 부른다(docs/features/admin/eval-screen-actions/design.md 의
     * 「문항 준비」). 지난 날짜의 줄이 사람 계정에 생기지 않게 평가 사용자가 아니면 거절한다. 판단 피드백과 알림은 남기지 않는다.
     *
     * @param madeDaysAgo 남긴 날이 며칠 전인가
     * @param closedDaysAgo 닫은 날이 며칠 전인가. {@code madeDaysAgo} 를 넘지 않는다
     * @param dropped 참이면 그만둔 할 일이고, 거짓이면 끝낸 할 일이다
     * @throws ApiException 평가 사용자가 아니면 FORBIDDEN
     */
    @Transactional
    public void prepareClosedForEvaluation(CurrentUser user, Long conversationId, String title, int madeDaysAgo, int closedDaysAgo, boolean dropped) {
        if (users.findById(user.id()).filter(AppUser::evaluation).isEmpty()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "only evaluation users prepare follow-ups");
        }
        Instant now = clock.instant();
        FollowUp row = FollowUp.opened(user.id(), conversationId, title, titleKey(title), null, false, now.minus(Duration.ofDays(madeDaysAgo)));
        Instant closed = now.minus(Duration.ofDays(closedDaysAgo));
        if (dropped) {
            row.drop(closed);
        } else {
            row.done(closed);
        }
        followUps.save(row);
    }


    /** 시나리오를 돌리기 전에 평가 사용자의 열린 할 일과 제안을 지운다. 끝난 줄과 다른 사용자는 남긴다. */
    @Transactional
    public int deleteOpenAndProposed(CurrentUser user) {
        return followUps.deleteByUserIdAndStatusIn(user.id(), LISTED);
    }


    /** 제안을 거절한다. {@code PROPOSED} 만 받는다. */
    public FollowUpSnapshot reject(CurrentUser user, UUID id) {
        return transition(user, id, "rejected", FollowUpStatus.PROPOSED, FollowUp::reject, FeedbackEventType.REJECTED);
    }


    /** 끝낸다. {@code OPEN} 만 받는다. 제안에서 온 할 일이면 사용자가 그 일을 해낸 실행 결과로 기록한다. */
    public FollowUpSnapshot done(CurrentUser user, UUID id) {
        return transition(user, id, "done", FollowUpStatus.OPEN, FollowUp::done, FeedbackEventType.EXECUTION_SUCCEEDED);
    }


    /**
     * 「하지 않기」 다. 챙기는 할 일은 {@code DROPPED} 로 닫고, 제안에서 온 할 일이면 받아들인 뒤 하지 않기로 한 것으로 기록한다. 받아들이지 않은 제안은 {@link #reject} 와 같다. 화면이
     * 읽은 뒤 상태가 바뀌었을 수 있어 상태를 읽고 정하고, 그 사이 또 바뀌었으면 충돌로 답한다.
     */
    public FollowUpSnapshot drop(CurrentUser user, UUID id) {
        boolean proposed = followUps.findByPublicIdAndUserId(id, user.id()).filter(row -> row.status() == FollowUpStatus.PROPOSED).isPresent();
        return proposed ? reject(user, id)
            : transition(user, id, "dropped", FollowUpStatus.OPEN, FollowUp::drop, FeedbackEventType.DISMISSED);
    }


    /** @param event 제안에서 온 할 일이면 남길 판단 피드백 사건 */
    private FollowUpSnapshot transition(
        CurrentUser user,
        UUID id,
        String action,
        FollowUpStatus from,
        BiConsumer<FollowUp, Instant> move,
        FeedbackEventType event) {
        Instant now = clock.instant();
        FollowUp saved = transactions.execute(status -> {
            FollowUp followUp = requireOwn(user, id);
            if (followUp.status() != from || followUp.expiredAt(now)) {
                throw notInState();
            }
            return moveLocked(followUp, action, move, event, now);
        });
        log.info("follow-up {} userId={} followUpId={}", action, user.id(), saved.publicId());
        return snapshot(saved);
    }


    /** 답과 함께 끝낼 때는 시작 자리를 확인한 같은 잠금 안에서 상태를 옮긴다. */
    public void finishLocked(FollowUp row) {
        moveLocked(row, "done", FollowUp::done, FeedbackEventType.EXECUTION_SUCCEEDED, clock.instant());
    }


    private FollowUp moveLocked(FollowUp followUp, String action, BiConsumer<FollowUp, Instant> move, FeedbackEventType event, Instant now) {
        move.accept(followUp, now);
        FollowUp moved = followUps.saveAndFlush(followUp);
        if (moved.proposedByAgent()) {
            feedback.record(
                feedbackOf(moved, event, FeedbackActor.USER, now).reason(action.toUpperCase(Locale.ROOT)));
        }
        if (moved.paymentActionId() != null && (moved.status() == FollowUpStatus.DONE || moved.status() == FollowUpStatus.DROPPED)) {
            // 결제 할 일이면 커밋 뒤 결제 묶음과 맡긴 일 카드를 닫게 알린다(docs/features/connectors/payment-handoff/design.md)
            events.publishEvent(new FollowUpClosed(moved.id(), moved.userId(), moved.paymentActionId(), moved.status() == FollowUpStatus.DONE));
        }
        return moved;
    }


    /**
     * 같은 제목의 열린 줄을 잠가 읽고, {@code PROPOSED} 면 받아들인다. 트랜잭션 안에서 부른다. 잠가 읽어 그 사이 화면에서 커밋한
     * 변경을 옛 값으로 덮지 않는다.
     *
     * <p>줄이 있을 때만 잠근다. 없는 제목을 잠그면 MySQL 이 유일 색인의 빈 자리를 잠가, 이웃한 자리에 첫 할 일을 넣는 다른 사용자와
     * 교착한다. 확인과 저장 사이에 같은 제목이 열리면 유일 제약이 막고 부르는 쪽이 다시 읽는다.
     *
     * <p>동작은 그 줄을 그대로 돌려줬으면 {@code reused}, 받아들였으면 {@code accepted} 다.
     */
    private Optional<Created> openTitle(CurrentUser user, String key, Instant now) {
        if (!followUps.existsByUserIdAndTitleKeyAndOpenMarker(user.id(), key, FollowUp.OPEN_MARKER)) {
            return Optional.empty();
        }
        return followUps
            .findForUpdateByUserIdAndTitleKeyAndOpenMarker(user.id(), key, FollowUp.OPEN_MARKER)
            .map(existing -> {
                if (existing.status() != FollowUpStatus.PROPOSED) {
                    return new Created(existing, "reused");
                }
                existing.accept(now);
                FollowUp accepted = followUps.saveAndFlush(existing);
                feedback.record(feedbackOf(accepted, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now)
                    .reason("DIRECT_CREATE"));
                return new Created(accepted, "accepted");
            });
    }


    /**
     * 같은 제목의 열린 줄이 있으면 제안은 받아들인다. 에이전트가 사용자가 시킨 할 일을 바로 만들 때 쓴다. 트랜잭션 안에서 부른다.
     *
     * @return 제안을 받아들였으면 참, 이미 챙기는 줄이면 거짓, 열린 줄이 없으면 빈 값
     */
    Optional<Boolean> acceptOpenTitle(CurrentUser user, String key, Instant now) {
        return openTitle(user, key, now).map(found -> "accepted".equals(found.action()));
    }


    /**
     * 더하기가 돌려줄 줄과 로그에 적을 동작이다.
     *
     * @param action 새로 만들었으면 {@code created}, 같은 열린 줄을 돌려줬으면 {@code reused}, 제안을 받아들였으면
     * {@code accepted}
     */
    private record Created(FollowUp followUp, String action) {
    }


    /**
     * 판단 피드백 사건이다. 열쇠는 {@code follow_up:<공개 식별자>} 이고, 판은 제목 열쇠다. 제목은 담지 않는다. 트랜잭션 안에서 부르면 커밋한
     * 뒤에 남는다.
     */
    static FeedbackEntry feedbackOf(
        FollowUp followUp, FeedbackEventType type, FeedbackActor actor, Instant now) {
        return FeedbackEntry.of(followUp.userId(), FeedbackSubjectType.FOLLOW_UP, followUp.publicId(), type, actor, now)
            .conversation(followUp.conversationId())
            .originExecution(followUp.proposedByExecutionId())
            .version(followUp.titleKey());
    }


    /** 고치기 전과 견주어 바뀐 칸 이름이다. 값은 담지 않는다. */
    private static List<String> changedFields(FollowUp before, String titleKey, Instant dueAt, boolean waiting) {
        List<String> changed = new ArrayList<>();
        if (!titleKey.equals(before.titleKey())) {
            changed.add("TITLE");
        }
        if (!Objects.equals(dueAt, before.dueAt())) {
            changed.add("DUE_AT");
        }
        if (waiting != before.waiting()) {
            changed.add("WAITING");
        }
        return changed;
    }


    /** 주인의 할 일을 잠그고 읽는다. 같은 줄을 바꾸는 요청이 서로 덮지 않게 한다. 트랜잭션 안에서 부른다. */
    private FollowUp requireOwn(CurrentUser user, UUID id) {
        return followUps
            .findByPublicIdAndUserIdForUpdate(id, user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "no such follow-up"));
    }


    /** 앞뒤 공백을 지운 제목이다. 비었거나 {@link #TITLE_MAX} 자를 넘으면 400 이다. */
    static String requireTitle(String title) {
        String stripped = title == null ? "" : title.strip();
        int length = stripped.codePointCount(0, stripped.length());
        if (length < 1 || length > TITLE_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "title must be 1 to 200 characters");
        }
        return stripped;
    }


    private static ApiException notInState() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "follow-up is not in a state for this action");
    }


    private static ApiException sameTitleOpen() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "another open follow-up has this title");
    }


    private FollowUpSnapshot snapshot(FollowUp followUp) {
        return snapshots(List.of(followUp)).getFirst();
    }


    /** 대화 번호를 한 번에 공개 식별자로 바꾼다. 지운 대화는 빠지므로 그 줄의 공개 식별자는 null 이다. */
    private List<FollowUpSnapshot> snapshots(List<FollowUp> rows) {
        Map<Long, UUID> publicIds = conversationIds.activePublicIdsOf(rows.stream()
            .map(FollowUp::conversationId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet()));
        Map<Long, PaymentTodoReadiness> payments = payments(rows);
        return rows.stream()
            .map(row -> snapshot(row, publicIds, row.paymentActionId() == null ? null : payments.get(row.paymentActionId())))
            .toList();
    }


    private FollowUpSnapshot snapshot(FollowUp row, Map<Long, UUID> publicIds, PaymentTodoReadiness payment) {
        StartDetail start = row.status().open() ? startDetails.read(row).orElse(null) : null;
        return new FollowUpSnapshot(
            row.publicId(),
            row.conversationId(),
            row.conversationId() == null ? null : publicIds.get(row.conversationId()),
            row.title(),
            row.dueAt(),
            row.waiting(),
            row.status(),
            row.proposedByAgent(),
            row.proposedByExecutionId(),
            row.createdAt(),
            row.updatedAt(),
            row.acceptedAt(),
            row.closedAt(),
            row.status() == FollowUpStatus.OPEN && payment == PaymentTodoReadiness.READY,
            row.status() == FollowUpStatus.OPEN && payment == PaymentTodoReadiness.WORK_ENDED,
            row.status() == FollowUpStatus.OPEN && payment == PaymentTodoReadiness.WORK_WAITING,
            start == null ? null : start.startText(),
            start == null ? null : start.proposal());
    }


    /** 주인을 확인한 결제 할 일 한 줄을 입력에 넣을 때도 화면과 같은 상태를 읽는다. */
    PaymentFollowUpReadiness paymentReadiness(FollowUp row) {
        return new PaymentFollowUpReadiness(payments(List.of(row)).get(row.paymentActionId()));
    }


    /** 열린 결제 할 일마다 그 결제를 지금 이어 갈 수 있는지다. */
    private Map<Long, PaymentTodoReadiness> payments(List<FollowUp> rows) {
        List<Long> payments = rows.stream().filter(row -> row.status() == FollowUpStatus.OPEN).map(FollowUp::paymentActionId)
            .filter(Objects::nonNull).toList();
        PaymentTodoStates states = payments.isEmpty() ? null : paymentStates.getIfAvailable();
        return states == null ? Map.of() : states.readiness(payments);
    }
}
