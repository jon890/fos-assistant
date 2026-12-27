package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.ConfirmCardOutcome;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 할 일 끝내기 확인 카드를 만들고 읽고, 「그대로 둠」 을 받는다. 설계는 {@code docs/features/proactive/follow-up-confirm-card/design.md} 의
 * 「카드 저장」, 「카드 상태」, 「API」 가 갖는다.
 *
 * <p>카드 한 장은 판단 피드백 사건({@code decision_feedback_event})의 줄이다. 카드가 생김({@code SURFACED})과 그대로 둠({@code DISMISSED})
 * 두 사건만 남기고, 열쇠는 {@code follow_up_confirm:<답 루트 실행 번호>:<할 일 공개 식별자>} 다. 제목과 기한, 상태는 담지 않고 읽을 때 할 일
 * 줄에서 정한다. 사건은 {@link ReactionLedger#append} 로 부르는 쪽 트랜잭션 안에서 넣어, 실패하면 부르는 쪽도 실패한다.
 *
 * <p>카드를 만드는 것은 끝내기 도구다. 할 일을 끝내는 것은 사람이 카드에서 누른 할 일 끝냄 API 뿐이다.
 */
@Slf4j
@Service
public class FollowUpConfirmCards {

    /** 그대로 둠 사건의 카드 열쇠다. */
    static final String CARD = "FOLLOW_UP_CONFIRM";
    static final String SHOW_REASON = "FOLLOW_UP_CONFIRM";
    static final String KEEP_REASON = "FOLLOW_UP_KEEP";

    /** 목록이 {@code ASK} 가 아닌 카드를 주는 최대 수다. 끝난 카드는 그 답이 화면에 있을 때만 그린다. */
    static final int RECENT_SETTLED = 100;

    private static final FeedbackSubjectType TYPE = FeedbackSubjectType.FOLLOW_UP_CONFIRM;
    private static final String PREFIX = TYPE.key("");
    private static final String KEEP_PREFIX = "follow_up_confirm_keep:";

    private final FollowUpRepository followUps;
    private final AppUserRepository users;
    private final ReactionLedger ledger;
    private final ConversationAccess conversations;
    private final TransactionTemplate transactions;
    private final Clock clock;


    // 생성자를 직접 쓴다. 잠금과 저장을 한 트랜잭션으로 감싸는 템플릿을 여기서 만든다.
    public FollowUpConfirmCards(
        FollowUpRepository followUps,
        AppUserRepository users,
        ReactionLedger ledger,
        ConversationAccess conversations,
        PlatformTransactionManager transactionManager,
        Clock clock) {
        this.followUps = followUps;
        this.users = users;
        this.ledger = ledger;
        this.conversations = conversations;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }


    /**
     * 그 답 아래에 그 할 일의 확인 카드를 만든다. 사용자 줄을 잠가 한 실행이 도구를 나란히 불러도 상한과 중복 확인이 차례로 돈다.
     *
     * @param conversationId 카드가 생길 대화의 번호
     * @param rootExecutionId 답의 루트 실행 번호
     * @param followUpId 끝내 달라고 한 할 일의 공개 식별자. 부르는 쪽이 잠금 밖에서 찾은 값이라 여기서 다시 읽는다
     */
    public ConfirmCardOutcome show(CurrentUser owner, Long conversationId, Long rootExecutionId, UUID followUpId) {
        ConfirmCardOutcome outcome = transactions.execute(status -> {
            users.findByIdForUpdate(owner.id());
            Optional<FollowUp> row = followUps.findByPublicIdAndUserId(followUpId, owner.id());
            if (row.isEmpty() || row.get().status() != FollowUpStatus.OPEN) {
                return ConfirmCardOutcome.NOT_OPEN;
            }
            List<ReactionRecord> events = ledger.eventsOfConversation(owner.id(), conversationId, TYPE);
            Set<String> kept = keptKeys(events);
            List<CardRef> shown = shownCards(events);
            if (shown.stream().anyMatch(card -> card.followUpId().equals(followUpId) && !kept.contains(card.subjectKey()))) {
                return ConfirmCardOutcome.EXISTS;
            }
            long inAnswer = shown.stream().filter(card -> card.answerExecutionId() == rootExecutionId).count();
            if (inAnswer >= FollowUpAgentRequests.MAX_DIRECT_PER_EXECUTION) {
                return ConfirmCardOutcome.TOO_MANY;
            }
            String key = subjectKey(rootExecutionId, followUpId);
            FeedbackEntry entry = FeedbackEntry
                .ofKey(owner.id(), TYPE, key, FeedbackEventType.SURFACED, FeedbackActor.AGENT, clock.instant())
                .reason(SHOW_REASON)
                .conversation(conversationId)
                .originExecution(rootExecutionId);
            return ledger.append(new ControlEntry(entry, null, null, key)) ? ConfirmCardOutcome.SHOWN : ConfirmCardOutcome.EXISTS;
        });
        log.info("follow-up confirm card userId={} executionId={} followUpId={} outcome={}",
            owner.id(), rootExecutionId, followUpId, outcome);
        return outcome;
    }


    /**
     * 요청자 대화의 카드를 만든 순으로 낸다. {@code ASK} 카드는 모두, 그 밖의 카드는 최근에 만든 {@value #RECENT_SETTLED} 장을 낸다.
     * 남의 대화는 다른 대화 경로와 같은 응답이다.
     */
    @Transactional(readOnly = true)
    public List<ConfirmCard> list(CurrentUser user, UUID conversationPublicId) {
        Long conversationId = conversations.requireOwn(user, conversationPublicId).id();
        List<ReactionRecord> events = ledger.eventsOfConversation(user.id(), conversationId, TYPE);
        Set<String> kept = keptKeys(events);
        List<CardRef> shown = shownCards(events);
        Map<UUID, FollowUp> rows = shown.isEmpty()
            ? Map.of()
            : followUps.findByUserIdAndPublicIdIn(user.id(), shown.stream().map(CardRef::followUpId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(FollowUp::publicId, Function.identity()));
        List<ConfirmCard> cards = shown.stream()
            .map(card -> card(card, rows.get(card.followUpId()), kept.contains(card.subjectKey())))
            .toList();
        return recent(cards);
    }


    /**
     * 카드에서 「아직이에요」 를 누른다. 할 일은 바꾸지 않는다. 할 일 줄을 잠가 같은 할 일의 끝냄과 차례로 돈다. 두 번 눌러도 한 줄이다.
     *
     * @throws ApiException 요청자의 그 카드나 할 일이 없으면 {@code FOLLOW_UP_NOT_FOUND}, 할 일이 챙기는 상태가 아니면
     * {@code FOLLOW_UP_STATE_CONFLICT}
     */
    @Transactional
    public ConfirmCard keep(CurrentUser user, UUID followUpId, long answerExecutionId) {
        String key = subjectKey(answerExecutionId, followUpId);
        // 할 일 줄을 먼저 잠근다. MySQL 의 REPEATABLE_READ 는 첫 일반 조회 때 스냅샷을 정하므로, 사건을 먼저 읽으면 같은 카드를 나란히 누른
        // 두 번째 요청이 앞 요청이 넣은 그대로 둠을 보지 못하고 같은 event_key 를 넣다 유일 제약에 걸린다(rule-68).
        FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(followUpId, user.id()).orElseThrow(FollowUpConfirmCards::notFound);
        ReactionRecord surfaced = ledger.byEventKey(user.id(), key).orElseThrow(FollowUpConfirmCards::notFound);
        if (row.status() != FollowUpStatus.OPEN) {
            throw new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "follow-up is not open");
        }
        FeedbackEntry entry = FeedbackEntry
            .ofKey(user.id(), TYPE, key, FeedbackEventType.DISMISSED, FeedbackActor.USER, clock.instant())
            .reason(KEEP_REASON)
            .conversation(surfaced.conversationId())
            .originExecution(answerExecutionId);
        boolean added = ledger.append(new ControlEntry(entry, CARD, null, KEEP_PREFIX + answerExecutionId + ":" + followUpId));
        log.info("follow-up confirm keep userId={} executionId={} followUpId={} added={}", user.id(), answerExecutionId, followUpId, added);
        return card(new CardRef(key, answerExecutionId, followUpId), row, true);
    }


    private static ConfirmCard card(CardRef ref, FollowUp row, boolean kept) {
        ConfirmCardState state = stateOf(row, kept);
        return state == ConfirmCardState.MISSING
            ? new ConfirmCard(ref.followUpId(), ref.answerExecutionId(), state, null, null)
            : new ConfirmCard(ref.followUpId(), ref.answerExecutionId(), state, row.title(), row.dueAt());
    }


    /** 할 일 상태가 앞선다. 카드가 생길 때 챙기던 줄은 되돌리기로만 제안이 되고, 거절은 그 제안에서만 간다. 그래서 둘 다 되돌린 것이다. */
    private static ConfirmCardState stateOf(FollowUp row, boolean kept) {
        if (row == null) {
            return ConfirmCardState.MISSING;
        }
        return switch (row.status()) {
            case DONE -> ConfirmCardState.DONE;
            case DROPPED -> ConfirmCardState.DROPPED;
            case OPEN -> kept ? ConfirmCardState.KEPT : ConfirmCardState.ASK;
            case PROPOSED, REJECTED -> ConfirmCardState.UNDONE;
        };
    }


    /** {@code ASK} 카드는 모두 남기고, 나머지는 뒤에서부터 {@value #RECENT_SETTLED} 장만 남긴다. 순서는 만든 순 그대로다. */
    private static List<ConfirmCard> recent(List<ConfirmCard> cards) {
        Set<Integer> dropped = new HashSet<>();
        int settled = 0;
        for (int index = cards.size() - 1; index >= 0; index--) {
            if (cards.get(index).state() != ConfirmCardState.ASK && ++settled > RECENT_SETTLED) {
                dropped.add(index);
            }
        }
        List<ConfirmCard> kept = new ArrayList<>(cards.size() - dropped.size());
        for (int index = 0; index < cards.size(); index++) {
            if (!dropped.contains(index)) {
                kept.add(cards.get(index));
            }
        }
        return kept;
    }


    private static Set<String> keptKeys(List<ReactionRecord> events) {
        return events.stream()
            .filter(event -> event.type() == FeedbackEventType.DISMISSED)
            .map(ReactionRecord::subjectKey)
            .collect(Collectors.toSet());
    }


    /** 카드가 생김 사건을 넣은 순서로 읽는다. 열쇠 모양이 맞지 않는 줄은 넘긴다. */
    private static List<CardRef> shownCards(List<ReactionRecord> events) {
        return events.stream()
            .filter(event -> event.type() == FeedbackEventType.SURFACED)
            .map(event -> CardRef.parse(event.subjectKey()))
            .flatMap(Optional::stream)
            .toList();
    }


    private static String subjectKey(long answerExecutionId, UUID followUpId) {
        return TYPE.key(answerExecutionId + ":" + followUpId);
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "no such follow-up confirm card");
    }


    /** 사건 열쇠에서 꺼낸 카드의 자리다. */
    private record CardRef(String subjectKey, long answerExecutionId, UUID followUpId) {

        static Optional<CardRef> parse(String subjectKey) {
            if (subjectKey == null || !subjectKey.startsWith(PREFIX)) {
                return Optional.empty();
            }
            String rest = subjectKey.substring(PREFIX.length());
            int colon = rest.indexOf(':');
            if (colon < 0) {
                return Optional.empty();
            }
            try {
                return Optional.of(new CardRef(subjectKey, Long.parseLong(rest.substring(0, colon)), UUID.fromString(rest.substring(colon + 1))));
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        }
    }
}
