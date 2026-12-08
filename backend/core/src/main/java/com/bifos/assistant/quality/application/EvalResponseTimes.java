package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.EvalResponseTimeRow;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemTiming;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.Percentiles;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 묶음 평가 문항의 응답 시간을 남기고 같은 묶음의 평가끼리 비교한다(응답 시간 추이 스펙 REQ11, DECISION4, DECISION19, DECISION32).
 *
 * <p>문항마다 첫 차례의 실행에서 첫 표시, 첫 글자, 완료를 읽어 문항 결과에 넣는다. 판정까지 가지 못한 문항도 관측한 값만 남긴다. 실행 전에 거절된 문항은
 * 시간이 없다. 비교는 시간 기록이 있는 문항만 모아 평가 한 번당 한 줄로 낸다. 시간 기록을 남기기 전의 평가는 나오지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalResponseTimes {

    /** 비교에 읽는 최근 평가 수다. 평가는 배포 뒤나 사람이 돌릴 때만 생겨 적다. */
    static final int RECENT_RUNS = 50;

    private final TurnDriver driver;
    private final ResponseTimeBundles responseTimes;
    private final QualityRunRepository rows;


    /** 문항 첫 차례의 실행 시간을 붙인다. 읽지 못하면 시간 없이 돌려준다. 문항이 쓴 대화마다 받아 둔 첫 실행 번호를 비운다. */
    ItemResult attach(ItemResult item) {
        Long first = null;
        for (Long conversationId : item.conversationIds()) {
            Long started = driver.takeFirstStarted(conversationId);
            first = first == null ? started : first;
        }
        if (first == null) {
            return item;
        }
        try {
            Long executionId = first;
            return responseTimes.timingOf(executionId)
                .map(timing -> item.withTiming(new ItemTiming(timing.firstDisplayMs(), timing.firstAnswerMs(), timing.completedMs())))
                .orElse(item);
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 응답 시간을 읽지 못했다 bundle={} question={}", item.bundle(), item.question(), ex);
            return item;
        }
    }


    /** 그룹의 최근 평가 가운데 그 묶음의 문항 시간이 있는 평가를 최근 것부터 한 줄씩 낸다. */
    @Transactional(readOnly = true)
    public List<EvalResponseTimeRow> compare(CurrentUser admin, String bundleId) {
        List<EvalResponseTimeRow> result = new ArrayList<>();
        for (QualityRun run : rows.findByGroupIdAndKindOrderByIdDesc(admin.groupId(), QualityRunKind.EVAL, PageRequest.of(0, RECENT_RUNS))) {
            EvalResult eval = run.evalResult();
            if (eval == null) {
                continue;
            }
            List<ItemTiming> timings = eval.items().stream()
                .filter(item -> bundleId.equals(item.bundle()) && item.timing() != null)
                .map(ItemResult::timing)
                .toList();
            if (timings.isEmpty()) {
                continue;
            }
            EvalResult.PinnedModel pinned = eval.model();
            result.add(new EvalResponseTimeRow(
                run.publicId(),
                run.startedAt(),
                pinned == null ? eval.tier() : null,
                pinned == null ? null : pinned.model(),
                median(timings, ItemTiming::firstDisplayMs),
                median(timings, ItemTiming::firstAnswerMs),
                median(timings, ItemTiming::completedMs),
                timings.size()));
        }
        return result;
    }


    private static Long median(List<ItemTiming> timings, Function<ItemTiming, Long> metric) {
        return Percentiles.of(timings.stream().map(metric).toList()).median();
    }
}
