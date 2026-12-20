package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.task.application.port.TabResumes;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 하다 만 일을 다시 시킨 기록이다(docs/features/agent/task-catalog/design.md 의 「숨기기와 시작 기록(PR3)」).
 *
 * <p>판단 피드백 사건({@code decision_feedback_event})의 줄이다. 주체는 {@code TASK_CATALOG_STOP}, 열쇠는 멈춤 열쇠마다
 * {@code task_catalog_stop:<멈춤 열쇠>}, 카드 열쇠는 {@code TASK_CATALOG} 다. 열쇠마다 번호가 가장 큰 제어 사건이 지금 값이다. 한 번에 다시 시킨
 * 일의 대표 멈춤 열쇠를 {@code subject_version} 에 적는다. 옛 화면이 숨긴 사건 줄은 남아 있어도 읽지 않는다. 사건 줄에는 열쇠와 정해 둔 까닭 코드만 있고 사용자 글은 없다.
 *
 * <p>쓰기는 부르는 쪽이 요청자의 사용자 줄을 잠근 트랜잭션 안에서 부른다(rule-68). 실패하면 부르는 쪽 동작도 실패한다.
 */
@Component
@RequiredArgsConstructor
public class CatalogStopLedger implements TabResumes {

    static final String CARD = "TASK_CATALOG";
    static final String RESUME = "TASK_CATALOG_RESUME";
    static final String RELEASE = "TASK_CATALOG_RELEASE";
    static final String RESTORE = "TASK_CATALOG_RESTORE";
    private static final FeedbackSubjectType STOP = FeedbackSubjectType.TASK_CATALOG_STOP;
    private static final String PREFIX = STOP.key("");

    private final ReactionLedger ledger;
    private final Clock clock;


    @Override
    public Set<String> resumedStops(Long userId, Collection<String> keys) {
        return controls(userId).entrySet().stream()
            .filter(entry -> keys.contains(entry.getKey()) && resumes(entry.getValue()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    }


    /**
     * 지금 다시 시킨 멈춤 열쇠다. 옛 화면이 숨긴 줄은 넣지 않는다(docs/features/agent/task-catalog/design.md 의
     * 「보드 대기 카드의 이어 하기(PR7)」 4번, 스펙 DECISION53).
     */
    public Set<String> resumed(Long userId) {
        return controls(userId).entrySet().stream()
            .filter(entry -> resumes(entry.getValue()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    }


    /** {@code since} 뒤에 탭이 다시 시키려고 놓은 멈춤과 놓은 시각이다. 지금 제어가 「다시 시킴」 인 멈춤은 빼서 다시 넣지 않는다. */
    public Map<String, Instant> released(Long userId, Instant since) {
        Map<String, ReactionRecord> controls = controls(userId);
        Map<String, Instant> released = new HashMap<>();
        for (ReactionRecord event : ledger.eventsSince(userId, STOP, FeedbackEventType.ACTED, since)) {
            String key = stopKey(event.subjectKey());
            ReactionRecord control = controls.get(key);
            if (RELEASE.equals(event.reasonCode()) && (control == null || !resumes(control))) {
                released.merge(key, event.occurredAt(), (left, right) -> left.isAfter(right) ? left : right);
            }
        }
        return released;
    }


    /** 그 일의 멈춤들에 「다시 시킴」 을 적는다. 사용자 줄 잠금 안에서 이미 다시 시켰는지 본 뒤 부른다. */
    public void resume(Long userId, List<String> keys, String lead, Long conversationId) {
        keys.forEach(key -> append(userId, key, FeedbackEventType.DISMISSED, RESUME, lead, conversationId));
    }


    /** 다시 시키려고 닫거나 그만둔 멈춤을 적는다. 다시 시키지 못하면 이 열쇠로 탭에 다시 넣는다. */
    public void release(Long userId, List<String> keys, Long conversationId) {
        keys.forEach(key -> append(userId, key, FeedbackEventType.ACTED, RELEASE, null, conversationId));
    }


    /** 그 멈춤들 가운데 지금 제어가 「다시 시킴」 인 것을 푼다. 다시 시키지 못했거나 대기 글을 취소했을 때다. */
    public void restoreResumed(Long userId, Collection<String> keys) {
        controls(userId).forEach((key, control) -> {
            if (keys.contains(key) && resumes(control)) {
                append(userId, key, FeedbackEventType.RESTORED, RESTORE, control.stateKey(), null);
            }
        });
    }


    /** 멈춤 열쇠마다 지금 제어다. */
    private Map<String, ReactionRecord> controls(Long userId) {
        Map<String, ReactionRecord> controls = new LinkedHashMap<>();
        ledger.currentControlsOfCard(userId, CARD, STOP).forEach(record -> controls.put(stopKey(record.subjectKey()), record));
        return controls;
    }


    private void append(Long userId, String key, FeedbackEventType type, String reason, String lead, Long conversationId) {
        String subjectKey = STOP.key(key);
        FeedbackEntry entry = FeedbackEntry.ofKey(userId, STOP, subjectKey, type, FeedbackActor.USER, clock.instant())
            .reason(reason)
            .version(lead)
            .conversation(conversationId);
        boolean control = type != FeedbackEventType.ACTED;
        ledger.append(new ControlEntry(entry, control ? CARD : null, null, null));
    }


    private static boolean resumes(ReactionRecord control) {
        return control.type() == FeedbackEventType.DISMISSED && RESUME.equals(control.reasonCode());
    }


    private static String stopKey(String subjectKey) {
        return subjectKey.substring(PREFIX.length());
    }
}
