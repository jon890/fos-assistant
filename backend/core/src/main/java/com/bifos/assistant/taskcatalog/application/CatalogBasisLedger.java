package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.taskcatalog.application.dto.BasisState;
import com.bifos.assistant.taskcatalog.application.dto.PastBasisState;
import com.bifos.assistant.taskcatalog.domain.type.CatalogReason;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.proactive.check.application.port.SuggestBases;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 할 일 화면 추천 탭에서 비서 제안을 숨기고, 빼 달라고 하고, 시작한 기록이다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」).
 *
 * <p>판단 피드백 사건({@code decision_feedback_event})의 줄이다. 주체는 {@code TASK_CATALOG_BASIS}, 열쇠는 {@code task_catalog_basis:<근거 해시>}, 카드
 * 열쇠는 {@code TASK_CATALOG} 다. 근거 해시는 정규화한 근거 글을 사용자 데이터 key 에서 뽑은 key 로 낸 HMAC-SHA256 의 앞 32자다. 마감 날짜처럼 짐작하기 쉬운
 * 근거를 사전 대입으로 되살리지 못하게 한다. KEK 가 없는 설치는 사용자 번호를 섞은 SHA-256 이다. 사건 줄에는 근거 글이 없다. 셋 모두 제어 사건이라 보관 정리
 * 뒤에도 마지막 제어가 남는다.
 *
 * <p>화면에 보인 기록({@code SHOWN})은 제어 사건이 아니라 카드 열쇠를 비운다. 까닭 칸도 비워 카드 번호와 시각만 남긴다.
 *
 * <p>쓰기는 부르는 쪽이 요청자의 사용자 줄을 잠근 트랜잭션 안에서 부른다(rule-68).
 */
@Component
@RequiredArgsConstructor
public class CatalogBasisLedger implements SuggestBases {

    /** 근거 해시의 글자 수다. 사건 열쇠 칸(80자)에 주체 머리와 함께 들어간다. */
    static final int KEY_LENGTH = 32;
    private static final String PURPOSE = "task_catalog:basis";
    private static final FeedbackSubjectType BASIS = FeedbackSubjectType.TASK_CATALOG_BASIS;
    private static final String PREFIX = BASIS.key("");

    private final ReactionLedger ledger;
    private final OwnedTextCipher cipher;
    private final Clock clock;


    @Override
    public String key(Long userId, String basis) {
        String hex = cipher.mac(KeyOwner.user(userId), PURPOSE, basis)
            .map(HexFormat.of()::formatHex)
            .orElseGet(() -> Sha256.hex(userId + "\u0000" + basis));
        return hex.substring(0, KEY_LENGTH);
    }


    @Override
    public Set<String> closed(Long userId) {
        return keys(userId, CatalogBasisLedger::blocks);
    }


    /** 그날 목록에서 뺄 근거 해시다. 숨기거나 시작한 근거에, 그 제안 하루에 빼 달라고 한 근거를 더한다. */
    Set<String> offToday(Long userId, Instant dayStart) {
        return keys(userId, control -> blocks(control) || excludedSince(control, dayStart));
    }


    private Set<String> keys(Long userId, Predicate<ReactionRecord> filter) {
        return controls(userId).entrySet().stream()
            .filter(entry -> filter.test(entry.getValue()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    }


    /** 다음 제안에서도 서버가 막는 제어인지다. 빼 달라고 한 것은 범위와 기간을 모델이 정하므로 막지 않는다. */
    private static boolean blocks(ReactionRecord control) {
        BasisState state = state(control);
        return state == BasisState.HIDDEN || state == BasisState.STARTED;
    }


    private static boolean excludedSince(ReactionRecord control, Instant since) {
        return state(control) == BasisState.EXCLUDED && !control.occurredAt().isBefore(since);
    }


    /** 근거 해시마다 지금 제어다. 숨겼으면 까닭이 {@code TASK_CATALOG_HIDE}, 시작했으면 {@code TASK_CATALOG_START}, 빼 달라고 했으면 {@code TASK_CATALOG_EXCLUDE} 인 {@code DISMISSED} 다. */
    Map<String, ReactionRecord> controls(Long userId) {
        Map<String, ReactionRecord> controls = new LinkedHashMap<>();
        ledger.currentControlsOfCard(userId, CatalogStopLedger.CARD, BASIS)
            .forEach(record -> controls.put(record.subjectKey().substring(PREFIX.length()), record));
        return controls;
    }


    /** 숨겼거나({@code HIDDEN}) 시작했거나({@code STARTED}) 빼 달라고 한({@code EXCLUDED}) 근거인지다. 아니면 {@code OPEN} 이다. */
    static BasisState state(ReactionRecord control) {
        if (control == null || control.type() != FeedbackEventType.DISMISSED) {
            return BasisState.OPEN;
        }
        if (CatalogReason.EXCLUDE.matches(control.reasonCode())) {
            return BasisState.EXCLUDED;
        }
        return CatalogReason.START.matches(control.reasonCode()) ? BasisState.STARTED : BasisState.HIDDEN;
    }


    /** 빼 달라고 한 시각이다. 그 상태가 아니면 null 이다. */
    static Instant excludedAt(ReactionRecord control) {
        return state(control) == BasisState.EXCLUDED ? control.occurredAt() : null;
    }


    /**
     * 지난 제안을 입력에 넣을 때의 상태다. 숨기거나 시작하거나 빼 달라고 했으면 {@link #state} 와 같고, 아니면 봤는지에 따라 {@code SEEN} 이나 {@code UNSEEN} 이다. 숨겼다가 되돌린 근거는
     * 본 기록이 없어도 사용자가 본 것이다.
     */
    static PastBasisState pastState(ReactionRecord control, boolean seen) {
        return switch (state(control)) {
            case HIDDEN -> PastBasisState.HIDDEN;
            case STARTED -> PastBasisState.STARTED;
            case EXCLUDED -> PastBasisState.EXCLUDED;
            case OPEN -> seen || control != null ? PastBasisState.SEEN : PastBasisState.UNSEEN;
        };
    }


    /** 그 시각 뒤로 화면에 보인 근거 해시다. */
    Set<String> seenSince(Long userId, Instant since) {
        return ledger.eventsSince(userId, BASIS, FeedbackEventType.SHOWN, since).stream()
            .map(record -> record.subjectKey().substring(PREFIX.length()))
            .collect(Collectors.toSet());
    }


    /** 그 근거의 카드가 화면에 보였다고 적는다. 같은 제안 하루에 다시 보내면 한 줄이다. */
    void seen(Long userId, String key, LocalDate day) {
        FeedbackEntry entry = FeedbackEntry.ofKey(userId, BASIS, BASIS.key(key), FeedbackEventType.SHOWN, FeedbackActor.USER, clock.instant());
        ledger.append(new ControlEntry(entry, null, null, "task_catalog_shown:" + key + ":" + day));
    }


    /** 그 근거를 숨긴다. 이미 숨기거나 시작했으면 넘긴다. 전에 빼 달라고 한 근거면 숨김이 대신한다. 같은 요청 키의 재전송은 한 줄이 된다. */
    void hide(Long userId, String key, String requestKey) {
        if (!blocks(controls(userId).get(key))) {
            append(userId, key, FeedbackEventType.DISMISSED, CatalogReason.HIDE, requestKey);
        }
    }


    /** 그 근거를 빼 달라고 했다고 적는다. 숨기거나 시작했거나 그 제안 하루에 이미 적었으면 넘긴다. */
    void exclude(Long userId, String key, Instant dayStart) {
        ReactionRecord control = controls(userId).get(key);
        if (!blocks(control) && !excludedSince(control, dayStart)) {
            append(userId, key, FeedbackEventType.DISMISSED, CatalogReason.EXCLUDE, null);
        }
    }


    /** 그 근거를 시작했다고 적는다. 이미 시작했으면 넘긴다. 숨긴 근거면 시작이 숨김을 대신한다. */
    void start(Long userId, String key) {
        ReactionRecord control = controls(userId).get(key);
        if (state(control) != BasisState.STARTED) {
            append(userId, key, FeedbackEventType.DISMISSED, CatalogReason.START, null);
        }
    }


    /** 숨긴 그 근거를 되돌린다. 숨기지 않았거나 시작한 근거면 아무것도 하지 않는다. */
    void restore(Long userId, String key) {
        ReactionRecord control = controls(userId).get(key);
        if (control != null && control.type() == FeedbackEventType.DISMISSED && CatalogReason.HIDE.matches(control.reasonCode())) {
            append(userId, key, FeedbackEventType.RESTORED, CatalogReason.RESTORE, null);
        }
    }


    private void append(Long userId, String key, FeedbackEventType type, CatalogReason reason, String requestKey) {
        String subjectKey = BASIS.key(key);
        FeedbackEntry entry = FeedbackEntry.ofKey(userId, BASIS, subjectKey, type, FeedbackActor.USER, clock.instant()).reason(reason.code());
        String eventKey = requestKey == null ? null : "task_catalog:" + Sha256.hex(type.name() + "|" + subjectKey + "|" + requestKey);
        ledger.append(new ControlEntry(entry, CatalogStopLedger.CARD, null, eventKey));
    }
}
