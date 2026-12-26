package com.bifos.assistant.quality.overview.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 고른 기간에 시작한 평가를 모아 센 값이다.
 *
 * @param previous 바로 앞 같은 길이의 기간. 돈 문항이 없으면 null
 * @param stuck 계속 막히는 문항. 이어진 횟수가 많은 것부터다
 * @param running 도는 중인 평가. 없으면 null
 */
public record EvalOverview(
    Instant from,
    Instant to,
    EvalTotals current,
    EvalTotals previous,
    List<EvalCauseRow> causes,
    List<StuckQuestion> stuck,
    List<EvalBundleUsage> bundles,
    List<EvalModelUsage> models,
    RunningEval running) {

    public EvalOverview {
        causes = List.copyOf(causes);
        stuck = List.copyOf(stuck);
        bundles = List.copyOf(bundles);
        models = List.copyOf(models);
    }
}
