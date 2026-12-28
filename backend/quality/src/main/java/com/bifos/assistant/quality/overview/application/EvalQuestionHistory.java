package com.bifos.assistant.quality.overview.application;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.overview.domain.EndedItem;
import com.bifos.assistant.quality.overview.domain.EndedItem.Planned;
import com.bifos.assistant.quality.overview.domain.EndedItem.QuestionKey;
import com.bifos.assistant.quality.overview.application.dto.EvalComparison;
import com.bifos.assistant.quality.overview.application.dto.EvalComparisonItem;
import com.bifos.assistant.quality.overview.application.dto.EvalExpectEntry;
import com.bifos.assistant.quality.overview.application.dto.EvalPreviousResult;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionDetail;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionResult;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionRow;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionText;
import com.bifos.assistant.quality.overview.application.dto.EvalTurnView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 평가 문항의 글과 지난 결과를 읽고, 평가 하나를 앞 결과와 견준다. 관리자인지는 부르는 쪽이 먼저 확인한다. */
@Service
@RequiredArgsConstructor
public class EvalQuestionHistory {

    /** 앞 결과를 찾으며 한 번에 읽는 평가 수다. */
    static final int PAGE_SIZE = 50;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EvalRunStore rows;
    private final EvalBundles bundles;
    private final Clock clock;


    /**
     * 평가의 문항마다 같은 문항을 같은 정한 모델로 돌린, 더 일찍 시작한 가장 가까운 결과를 찾는다. 단계로 돈 평가는 같은 단계끼리 견준다. 건너뛰었거나 보내지 못한 결과는
     * 견줄 시간과 비용이 없어 고르지 않는다. 운영 결과와 로컬 결과는 서로 견주지 않는다.
     *
     * @throws ApiException 없거나 다른 그룹의 평가면 {@code QUALITY_EVAL_NOT_FOUND}
     */
    public EvalComparison comparison(CurrentUser admin, UUID publicId) {
        QualityRun run = rows.findByPublicId(publicId)
            .filter(found -> found.groupId().equals(admin.groupId()) && found.kind() == QualityRunKind.EVAL)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval"));
        EvalResult eval = run.evalResult();
        Map<QuestionKey, EvalPreviousResult> previous = previous(run, Planned.of(eval),
            new HashSet<>(eval.items().stream().map(QuestionKey::of).toList()));
        return new EvalComparison(run.publicId(), eval.items().stream()
            .map(item -> new EvalComparisonItem(item.bundle(), item.question(), previous.get(QuestionKey.of(item))))
            .toList());
    }


    /**
     * 평가가 도는 문항을 도는 순서로 낸다. 마지막 결과는 이 서버가 돌린 것만 본다.
     *
     * @throws ApiException 모르는 묶음이면 {@code QUALITY_EVAL_BUNDLE_UNKNOWN}
     */
    public List<EvalQuestionRow> questions(CurrentUser admin, String bundleId) {
        EvalBundle bundle = bundles.find(bundleId)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_BUNDLE_UNKNOWN, "no such eval bundle"));
        Map<QuestionKey, EndedItem> last = new HashMap<>();
        // 오래된 것부터 읽으므로 뒤에 넣은 것이 마지막 결과다
        rows.findOperationsStartedSince(admin.groupId(), QualityRunKind.EVAL, since(EvalOverviewService.MAX_DAYS)).stream().flatMap(EndedItem::of)
            .forEach(found -> last.put(found.key(), found));
        return bundle.questions().stream()
            .map(question -> new EvalQuestionRow(question.id(), question.tag(), question.turns().size(),
                Optional.ofNullable(last.get(new QuestionKey(bundleId, question.id()))).map(EvalQuestionHistory::result).orElse(null)))
            .toList();
    }


    /**
     * 문항 하나의 글과 기간 안의 결과다. 쉬거나 빠진 옛 문항도 결과가 있으면 낸다.
     *
     * @throws ApiException {@code days} 가 1 부터 90 밖이면 {@code VALIDATION_FAILED}, 글도 결과도 없으면 {@code QUALITY_EVAL_NOT_FOUND}
     */
    public EvalQuestionDetail question(CurrentUser admin, String bundleId, String questionId, int days) {
        QuestionKey key = new QuestionKey(bundleId, questionId);
        List<EvalQuestionResult> results = finished(admin, days).filter(found -> found.key().equals(key)).map(EvalQuestionHistory::result).toList().reversed();
        Optional<EvalBundle> bundle = bundles.find(bundleId);
        EvalQuestionText text = bundle.flatMap(found -> found.questions().stream()
            .filter(question -> question.id().equals(questionId))
            .findFirst()
            .map(question -> text(question, found.timeoutMinutes()))).orElse(null);
        if (text == null && results.isEmpty()) {
            throw new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval question");
        }
        return new EvalQuestionDetail(bundleId, bundles.titles().getOrDefault(bundleId, bundleId), questionId, text, results);
    }


    private Map<QuestionKey, EvalPreviousResult> previous(QualityRun run, Planned planned, Set<QuestionKey> wanted) {
        Map<QuestionKey, EvalPreviousResult> found = new HashMap<>();
        QualityRun before = run;
        while (found.size() < wanted.size()) {
            List<QualityRun> page = rows.findStartedEarlier(before, PAGE_SIZE);
            // 최근 평가부터 오므로, 한 평가 안에서도 마지막 회차부터 본다
            page.stream().flatMap(earlier -> EndedItem.of(earlier).toList().reversed().stream())
                .filter(item -> item.sent() && item.planned().equals(planned) && wanted.contains(item.key()))
                .forEach(item -> found.putIfAbsent(item.key(), previous(item)));
            if (page.size() < PAGE_SIZE) {
                break;
            }
            before = page.getLast();
        }
        return found;
    }


    private static EvalPreviousResult previous(EndedItem found) {
        ItemUsage usage = found.item().usage();
        return new EvalPreviousResult(found.run().publicId(), found.item().status(), found.item().elapsedMs(),
            usage == null ? null : usage.inputTokens(), usage == null ? null : usage.outputTokens(), usage == null ? null : usage.costMicros(),
            usage == null ? null : usage.currency());
    }


    private static EvalQuestionResult result(EndedItem found) {
        ItemUsage usage = found.item().usage();
        return new EvalQuestionResult(found.run().publicId(), found.attempt(), found.item().definitionVersion(), found.run().source(),
            found.startedAt(), found.item().status(), found.cause(), found.item().reasonCode(),
            found.rule(), found.item().failures(), found.item().stoppedTurn(), found.planned().tier(), found.planned().model(), found.served(), found.mismatched(),
            found.item().elapsedMs(), usage == null ? null : usage.inputTokens(), usage == null ? null : usage.outputTokens(),
            usage == null ? null : usage.costMicros(), usage == null ? null : usage.currency());
    }


    /** 그룹의 평가에서 기간 안에 끝난 문항이다. 로컬 결과도 든다. 오래된 것부터다. */
    private Stream<EndedItem> finished(CurrentUser admin, int days) {
        return rows.findStartedSince(admin.groupId(), QualityRunKind.EVAL, since(days)).stream().flatMap(EndedItem::of);
    }


    private Instant since(int days) {
        return clock.instant().minus(EvalOverviewService.days(days));
    }


    private static EvalQuestionText text(EvalQuestion question, int timeoutMinutes) {
        return new EvalQuestionText(question.tag(), question.turns().stream().map(EvalQuestionHistory::turn).toList(), expect(question.expect()),
            timeoutMinutes);
    }


    private static EvalTurnView turn(EvalTurn turn) {
        return new EvalTurnView(turn.text(), turn.attachment(), turn.newConversation(),
            turn.card() == null ? null : turn.card().name().toLowerCase(Locale.ROOT), turn.actions().stream().map(action -> action.type().key()).toList());
    }


    private static List<EvalExpectEntry> expect(EvalExpect expect) {
        return expect.byName().entrySet().stream()
            .map(entry -> new EvalExpectEntry(entry.getKey(),
                entry.getValue() instanceof String text ? text : JSON.writeValueAsString(entry.getValue())))
            .toList();
    }
}
