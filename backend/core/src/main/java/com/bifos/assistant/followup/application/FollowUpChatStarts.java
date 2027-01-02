package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.dto.ChatStart;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 카드를 누르지 않고 대화에서 부탁한 제안을 「대화에서 시작함」 으로 내리고, 잘못 내린 것을 되돌린다(docs/features/proactive/attention/flow.md 의
 * 「대화에서 시작한 제안」).
 *
 * <p>어느 제안과 같은 일인지는 모델이 번호로 고르고, 여기서는 요청자의 열린 제안인지만 본다. 제목이나 말을 견주지 않는다. 내린 제안은 받아들인 것으로 적는다.
 *
 * <p>어느 답이 내렸는지는 판단 피드백 사건으로 남긴다. 열쇠는 {@code follow_up_started:<답 루트 실행 번호>:<할 일 공개 식별자>} 이고, 내림은
 * {@code SURFACED}, 되돌림은 {@code RESTORED} 다. 제목은 담지 않고 읽을 때 할 일 줄에서 꺼낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowUpChatStarts {

    static final String STARTED_REASON = "STARTED_IN_CHAT";
    static final String UNDO_REASON = "START_UNDONE";

    /** 목록이 주는 최대 수다. 최근에 내린 것부터 센다. */
    static final int RECENT = 100;

    private static final FeedbackSubjectType TYPE = FeedbackSubjectType.FOLLOW_UP_STARTED;
    private static final String PREFIX = TYPE.key("");
    private static final String UNDO_PREFIX = "follow_up_started_undo:";

    /** 되돌릴 수 있는 상태다. 비서가 같은 답에서 일을 마쳐 이미 끝냈을 수 있다. 사용자가 그만둔 할 일은 되돌리지 않는다. */
    private static final Set<FollowUpStatus> UNDOABLE = Set.of(FollowUpStatus.OPEN, FollowUpStatus.DONE);

    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;
    private final FollowUpService service;
    private final ProposalHomes homes;
    private final ReactionLedger ledger;
    private final DecisionFeedbackRecorder feedback;
    private final ConversationAccess conversations;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 요청자의 열린 제안을 받아들인 할 일로 바꾸고 그 답의 줄을 남긴다. 사람이 보낸 글로 시작한 실행인지는 부르는 쪽이 본다.
     *
     * @param conversationId 부탁을 받은 대화 번호
     * @param rootExecutionId 답의 루트 실행 번호
     * @return 챙기게 된 할 일. 요청자의 열린 제안이 아니거나 이 답이 내린 것을 사용자가 이미 되돌렸으면 비어 있다. 같은 답이 다시 불렀으면 같은 결과다
     */
    public Optional<FollowUpSnapshot> start(CurrentUser user, Long conversationId, Long rootExecutionId, UUID followUpId) {
        boolean started = Boolean.TRUE.equals(transactions.execute(status -> accept(user, conversationId, rootExecutionId, followUpId)));
        log.info("follow-up chat start userId={} executionId={} followUpId={} started={}", user.id(), rootExecutionId, followUpId, started);
        return started ? service.list(user).stream().filter(row -> row.publicId().equals(followUpId)).findFirst() : Optional.empty();
    }


    /** 할 일 줄을 먼저 잠가 카드의 단추와 되돌리기, 나란한 호출이 차례로 돌게 한다(rule-68). */
    private boolean accept(CurrentUser user, Long conversationId, Long rootExecutionId, UUID followUpId) {
        FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(followUpId, user.id()).orElse(null);
        if (row == null) {
            return false;
        }
        Instant now = clock.instant();
        String key = subjectKey(rootExecutionId, followUpId);
        if (row.status() == FollowUpStatus.OPEN) {
            return ledger.byEventKey(user.id(), key).isPresent();
        }
        if (row.status() != FollowUpStatus.PROPOSED || row.expiredAt(now)) {
            return false;
        }
        FeedbackEntry line = FeedbackEntry.ofKey(user.id(), TYPE, key, FeedbackEventType.SURFACED, FeedbackActor.AGENT, now)
            .reason(STARTED_REASON)
            .conversation(conversationId)
            .originExecution(rootExecutionId);
        if (!ledger.append(new ControlEntry(line, null, null, key))) {
            // 이 답이 내린 것을 답이 끝나기 전에 사용자가 되돌렸다. 다시 내리지 않는다
            return false;
        }
        row.accept(now);
        // 실제로 새 제안을 내린 경우에만 권한을 새 실행에 준다. 앞선 단추의 진행 자리는 지우지 않는다.
        details.read(row).filter(detail -> detail.started() != null && detail.started().requiresCompletionConfirmation())
            .ifPresent(detail -> details.write(row, detail.completionFromChat(rootExecutionId)));
        followUps.saveAndFlush(row);
        feedback.record(FollowUpService.feedbackOf(row, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now).reason(STARTED_REASON));
        return true;
    }


    /**
     * 잘못 내린 제안을 다시 띄운다. 이미 시작한 일은 멈추지 않는다. 살펴보기 제안의 만료는 되돌린 때부터 다시 센다. 거절로 적지 않는다.
     *
     * @throws ApiException 요청자의 그 할 일이나 그 답의 줄이 없으면 {@code FOLLOW_UP_NOT_FOUND}, 챙기거나 끝낸 할 일이 아니거나 이미 되돌렸거나 같은 제목의 다른 줄이
     * 열려 있으면 {@code FOLLOW_UP_STATE_CONFLICT}
     */
    public FollowUpSnapshot undo(CurrentUser user, UUID followUpId, long answerExecutionId) {
        try {
            transactions.executeWithoutResult(status -> restore(user, followUpId, answerExecutionId));
        } catch (DataIntegrityViolationException ex) {
            // 되돌리는 사이에 같은 제목의 줄이 열렸다
            throw new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "another open follow-up has this title", ex);
        }
        log.info("follow-up chat start undone userId={} executionId={} followUpId={}", user.id(), answerExecutionId, followUpId);
        return service.list(user).stream().filter(row -> row.publicId().equals(followUpId)).findFirst().orElseThrow(FollowUpChatStarts::notFound);
    }


    private void restore(CurrentUser user, UUID followUpId, long answerExecutionId) {
        FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(followUpId, user.id()).orElseThrow(FollowUpChatStarts::notFound);
        String key = subjectKey(answerExecutionId, followUpId);
        ReactionRecord started = ledger.byEventKey(user.id(), key).orElseThrow(FollowUpChatStarts::notFound);
        Instant now = clock.instant();
        if (!UNDOABLE.contains(row.status())
            || row.status() == FollowUpStatus.DONE && homes.titleTaken(user.id(), row.titleKey(), now)) {
            throw conflict();
        }
        FeedbackEntry line = FeedbackEntry.ofKey(user.id(), TYPE, key, FeedbackEventType.RESTORED, FeedbackActor.USER, now)
            .reason(UNDO_REASON)
            .conversation(started.conversationId())
            .originExecution(answerExecutionId);
        if (!ledger.append(new ControlEntry(line, null, null, UNDO_PREFIX + answerExecutionId + ":" + followUpId))) {
            throw conflict();
        }
        row.proposeAgain(row.dedupeKey() == null ? null : now.plus(FollowUpSuggestions.TTL), now);
        followUps.saveAndFlush(row);
        feedback.record(FollowUpService.feedbackOf(row, FeedbackEventType.RESTORED, FeedbackActor.USER, now).reason(UNDO_REASON));
    }


    /** 요청자 대화에서 답이 내린 제안 가운데 되돌릴 수 있는 것을 내린 순으로 낸다. 남의 대화는 다른 대화 경로와 같은 응답이다. */
    @Transactional(readOnly = true)
    public List<ChatStart> list(CurrentUser user, UUID conversationPublicId) {
        List<Place> places = places(user.id(), conversations.requireOwn(user, conversationPublicId).id()).toList();
        List<Place> recent = places.subList(Math.max(0, places.size() - RECENT), places.size());
        if (recent.isEmpty()) {
            return List.of();
        }
        Map<UUID, FollowUp> rows = followUps
            .findByUserIdAndPublicIdIn(user.id(), recent.stream().map(Place::followUpId).collect(Collectors.toSet())).stream()
            .filter(row -> UNDOABLE.contains(row.status()))
            .collect(Collectors.toMap(FollowUp::publicId, Function.identity()));
        return recent.stream()
            .filter(place -> rows.containsKey(place.followUpId()))
            .map(place -> new ChatStart(place.followUpId(), place.answerExecutionId(), rows.get(place.followUpId()).title()))
            .toList();
    }


    /** 그 대화의 그 답들이 내린 뒤 되돌리지 않은 할 일이다. 자동으로 온 결과가 어느 할 일의 것인지 찾을 때 쓴다. */
    @Transactional(readOnly = true)
    public Set<String> startedBy(Long userId, Long conversationId, Collection<Long> rootExecutionIds) {
        return rootExecutionIds.isEmpty() ? Set.of() : places(userId, conversationId)
            .filter(place -> rootExecutionIds.contains(place.answerExecutionId()))
            .map(place -> place.followUpId().toString())
            .collect(Collectors.toUnmodifiableSet());
    }


    /** 그 대화의 어느 답이든 그 할 일을 시작했고 되돌리지 않았는가. */
    boolean startedIn(Long userId, Long conversationId, UUID followUpId) {
        return places(userId, conversationId).anyMatch(place -> place.followUpId().equals(followUpId));
    }


    /** 시작과 되돌리기는 할 일을 잠그고 적는다. 같은 잠금 안에서 모든 대화를 통틀어 마지막 시작을 확인한다. */
    public Optional<Long> startExecution(Long userId, UUID followUpId) {
        return ledger.latestBySuffix(userId, TYPE, ":" + followUpId)
            .filter(event -> event.type() == FeedbackEventType.SURFACED)
            .map(event -> Place.of(event.subjectKey()).answerExecutionId());
    }


    /** 답 저장 중 앞선 일반 조회 뒤에 되돌린 경우도 보도록 유일한 되돌림 열쇠를 잠금 조회한다. */
    public boolean undoneNow(Long userId, UUID followUpId, long executionId) {
        return ledger.existsNow(userId, UNDO_PREFIX + executionId + ":" + followUpId);
    }


    private Stream<Place> places(Long userId, Long conversationId) {
        List<ReactionRecord> events = ledger.eventsOfConversation(userId, conversationId, TYPE);
        Set<String> undone = events.stream().filter(event -> event.type() == FeedbackEventType.RESTORED)
            .map(ReactionRecord::subjectKey).collect(Collectors.toSet());
        return events.stream()
            .filter(event -> event.type() == FeedbackEventType.SURFACED && !undone.contains(event.subjectKey()))
            .map(event -> Place.of(event.subjectKey()));
    }


    private static String subjectKey(long answerExecutionId, UUID followUpId) {
        return TYPE.key(answerExecutionId + ":" + followUpId);
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "no such chat start");
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "this chat start cannot be undone");
    }


    /** 사건 열쇠에서 꺼낸 자리다. 열쇠는 {@link #subjectKey} 만 만든다. */
    private record Place(long answerExecutionId, UUID followUpId) {

        static Place of(String subjectKey) {
            String[] parts = subjectKey.substring(PREFIX.length()).split(":", 2);
            return new Place(Long.parseLong(parts[0]), UUID.fromString(parts[1]));
        }
    }
}
