package com.bifos.assistant.quality.overview.application;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.overview.application.dto.EvalCauseCounts;
import com.bifos.assistant.quality.overview.domain.EndedItem;
import com.bifos.assistant.quality.overview.domain.EndedItem.Planned;
import com.bifos.assistant.quality.overview.domain.ItemSum;
import com.bifos.assistant.quality.overview.application.dto.EvalBundleUsage;
import com.bifos.assistant.quality.overview.application.dto.EvalCauseRow;
import com.bifos.assistant.quality.overview.application.dto.EvalModelUsage;
import com.bifos.assistant.quality.overview.application.dto.EvalOverview;
import com.bifos.assistant.quality.overview.application.dto.EvalOverviewSource;
import com.bifos.assistant.quality.overview.application.dto.EvalTotals;
import com.bifos.assistant.quality.overview.application.dto.RunningEval;
import com.bifos.assistant.quality.overview.application.dto.StuckQuestion;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 고른 기간의 평가를 모아 계속 막히는 문항과 까닭, 모델, 시간, 비용을 센다. 관리자인지는 부르는 쪽이 먼저 확인한다.
 *
 * <p>평가 기록의 줄을 기간으로 읽어 메모리에서 센다. 미리 센 값은 두지 않는다. 평가가 시작한 시각으로 기간을 나누고, 도는 평가도 끝난 문항은 센다.
 */
@Service
@RequiredArgsConstructor
public class EvalOverviewService {

    public static final int MAX_DAYS = 90;
    /** 이만큼 이어서 통과하지 못하면 계속 막힌 것으로 본다. 모델의 답은 흔들려 한 번의 실패는 까닭이 되지 않는다. */
    static final int STUCK_STREAK = 2;
    static final int MAX_STUCK = 50;

    private final EvalRunStore rows;
    private final EvalBundles bundles;
    private final Clock clock;


    /**
     * @param days 지금부터 거꾸로 센 날 수
     * @param source 로컬 결과도 셀지. 계속 막히는 문항과 모델마다의 평균 시간은 어느 쪽이어도 로컬 결과를 세지 않는다. 고치는 중인 코드와 다른 컴퓨터로 돌아 운영에서
     * 막히거나 느린 것을 뜻하지 않는다
     * @throws ApiException {@code days} 가 1 부터 90 밖이면 {@code VALIDATION_FAILED}
     */
    public EvalOverview overview(CurrentUser admin, int days, EvalOverviewSource source) {
        Duration length = days(days);
        Instant to = clock.instant();
        Instant from = to.minus(length);
        List<QualityRun> runs = source == EvalOverviewSource.ALL
            ? rows.findStartedSince(admin.groupId(), QualityRunKind.EVAL, from.minus(length))
            : rows.findOperationsStartedSince(admin.groupId(), QualityRunKind.EVAL, from.minus(length));
        Map<Boolean, List<EndedItem>> byPeriod = runs.stream().flatMap(EndedItem::of)
            .collect(Collectors.partitioningBy(found -> !found.run().startedAt().isBefore(from)));
        List<EndedItem> current = byPeriod.get(true);
        Map<String, String> titles = bundles.titles();
        EvalTotals previous = totals(byPeriod.get(false));
        return new EvalOverview(from, to, totals(current), previous.items() == 0 ? null : previous, causes(current),
            stuck(current.stream().filter(found -> !found.local()).toList(), titles),
            bundleUsages(current, titles), models(current), running(admin, titles));
    }


    /** 날 수를 확인해 기간으로 바꾼다. */
    static Duration days(int days) {
        if (days < 1 || days > MAX_DAYS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "days must be between 1 and " + MAX_DAYS);
        }
        return Duration.ofDays(days);
    }


    private static EvalTotals totals(List<EndedItem> items) {
        ItemSum sum = ItemSum.of(items);
        int runs = (int)items.stream().filter(EndedItem::ran).map(found -> found.run().publicId()).distinct().count();
        return new EvalTotals(runs, sum.ran(), sum.passed(), counts(sum), items.size() - sum.ran(), sum.elapsedMs(), sum.inputTokens(),
            sum.outputTokens(), sum.costMicros(), sum.currency(), sum.costUnknown());
    }


    private static EvalCauseCounts counts(ItemSum sum) {
        return new EvalCauseCounts(count(sum, EvalCause.ANSWER), count(sum, EvalCause.ENVIRONMENT), count(sum, EvalCause.TIMED_OUT),
            count(sum, EvalCause.UNKNOWN));
    }


    private static int count(ItemSum sum, EvalCause cause) {
        return sum.causes().getOrDefault(cause, 0L).intValue();
    }


    private static List<EvalCauseRow> causes(List<EndedItem> items) {
        return grouped(items.stream().filter(EndedItem::notPassed).toList(),
            found -> new CauseKey(found.cause(), found.item().reasonCode(), found.rule())).entrySet().stream()
                .map(entry -> {
                    CauseKey key = entry.getKey();
                    ItemSum sum = ItemSum.of(entry.getValue());
                    int questions = (int)entry.getValue().stream().map(EndedItem::key).distinct().count();
                    return new EvalCauseRow(key.cause(), key.reasonCode(), key.rule(), sum.ran(), questions, sum.costMicros(), sum.currency(),
                        sum.costUnknown());
                })
                .sorted(Comparator.comparingInt(EvalCauseRow::count).reversed())
                .toList();
    }


    private static List<StuckQuestion> stuck(List<EndedItem> items, Map<String, String> titles) {
        return grouped(items.stream().filter(EndedItem::ran).toList(), EndedItem::key).values().stream()
            .map(results -> stuckQuestion(results, titles))
            .filter(Objects::nonNull)
            .sorted(Comparator.comparingInt(StuckQuestion::streak)
                .thenComparingInt(StuckQuestion::notPassed)
                .thenComparing(StuckQuestion::costMicros, Comparator.nullsFirst(Comparator.naturalOrder()))
                .reversed()
                .thenComparing(StuckQuestion::bundle)
                .thenComparing(StuckQuestion::question))
            .limit(MAX_STUCK)
            .toList();
    }


    /**
     * @param results 한 문항의 돈 결과. 오래된 것부터다
     * @return 마지막 결과까지 이어서 막힌 횟수가 모자라면 null
     */
    private static StuckQuestion stuckQuestion(List<EndedItem> results, Map<String, String> titles) {
        List<EndedItem> streak = new ArrayList<>();
        for (EndedItem found : results.reversed()) {
            if (found.passed()) {
                break;
            }
            streak.add(found);
        }
        if (streak.size() < STUCK_STREAK) {
            return null;
        }
        EndedItem last = results.getLast();
        Instant lastPassedAt = results.reversed().stream().filter(EndedItem::passed).findFirst().map(EndedItem::startedAt).orElse(null);
        ItemSum sum = ItemSum.of(results);
        String bundle = last.item().bundle();
        return new StuckQuestion(bundle, title(titles, bundle), last.item().question(), sum.ran(), sum.ran() - sum.passed(), streak.size(),
            counts(ItemSum.of(streak)), last.item().reasonCode(), last.rule(), last.item().stoppedTurn(), last.startedAt(), lastPassedAt, sum.elapsedMs(), sum.costMicros(),
            sum.currency(), sum.costUnknown(), last.run().publicId());
    }


    private static List<EvalBundleUsage> bundleUsages(List<EndedItem> items, Map<String, String> titles) {
        return grouped(items.stream().filter(EndedItem::ran).toList(), found -> found.item().bundle()).entrySet().stream()
            .map(entry -> {
                ItemSum sum = ItemSum.of(entry.getValue());
                return new EvalBundleUsage(entry.getKey(), title(titles, entry.getKey()), sum.ran(), sum.passed(), sum.elapsedMs(), sum.costMicros(),
                    sum.currency(), sum.costUnknown());
            })
            .sorted(Comparator.comparing(EvalBundleUsage::bundle))
            .toList();
    }


    private static List<EvalModelUsage> models(List<EndedItem> items) {
        return grouped(items.stream().filter(EndedItem::ran).toList(), EndedItem::planned).entrySet().stream()
            .map(entry -> model(entry.getKey(), entry.getValue()))
            .sorted(Comparator.comparingInt(EvalModelUsage::ran).reversed())
            .toList();
    }


    private static EvalModelUsage model(Planned planned, List<EndedItem> items) {
        ItemSum sum = ItemSum.of(items);
        List<EndedItem> timed = items.stream().filter(found -> !found.local() && found.sent()).toList();
        return new EvalModelUsage(planned.tier(), planned.model(), items.stream().flatMap(found -> found.served().stream()).distinct().toList(),
            sum.ran(), sum.passed(), timed.isEmpty() ? null : ItemSum.of(timed).elapsedMs() / timed.size(), sum.inputTokens(), sum.outputTokens(), sum.costMicros(),
            sum.currency(), sum.costUnknown(), (int)items.stream().filter(EndedItem::mismatched).count());
    }


    private RunningEval running(CurrentUser admin, Map<String, String> titles) {
        return rows.findRunning(admin.groupId(), QualityRunKind.EVAL)
            .map(run -> {
                List<ItemResult> items = run.evalResult().items();
                ItemResult now = items.stream().filter(item -> item.status() == EvalItemStatus.RUNNING).findFirst().orElse(null);
                int finished = (int)items.stream().filter(item -> item.status() != EvalItemStatus.RUNNING).count();
                return now == null
                    ? new RunningEval(run.publicId(), run.startedAt(), run.itemCount(), finished, null, null, null, null, null)
                    : new RunningEval(run.publicId(), run.startedAt(), run.itemCount(), finished, now.bundle(), title(titles, now.bundle()), now.question(),
                        now.startedAt(), now.runningTurn());
            })
            .orElse(null);
    }


    /** 평가 DB 에 없는 옛 묶음은 식별자를 보인다. */
    private static String title(Map<String, String> titles, String bundle) {
        return titles.getOrDefault(bundle, bundle);
    }


    /** 처음 나온 순서로 묶는다. 묶음 안의 순서도 받은 순서다. */
    private static <K> Map<K, List<EndedItem>> grouped(List<EndedItem> items, Function<EndedItem, K> key) {
        return items.stream().collect(Collectors.groupingBy(key, LinkedHashMap::new, Collectors.toList()));
    }


    private record CauseKey(EvalCause cause, String reasonCode, String rule) {
    }
}
