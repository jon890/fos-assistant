package com.bifos.assistant.admin.usage.presentation;

import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeBundle;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeKindBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeMetric;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeRoundTrips;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 응답 시간 묶음 API 의 응답 모양이다. 계약은 {@code contracts/control-plane/admin/response-time.yaml} 의 {@code ResponseTimeView} 다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ResponseTimeAdminDtos {

    /** 고른 단계, 고를 수 있는 단계, 종류마다의 묶음이다. */
    public record ResponseTimeView(String tier, List<ResponseTimeTierView> tiers, List<ResponseTimeKindView> kinds) {

        static ResponseTimeView of(String tier, List<ResponseTimeTierView> tiers, List<ResponseTimeKindBundles> kinds) {
            return new ResponseTimeView(tier, tiers, kinds.stream().map(ResponseTimeKindView::from).toList());
        }
    }

    public record ResponseTimeTierView(String tier, String label) {
    }

    public record ResponseTimeKindView(String kind, int awaitingResults, List<ResponseTimeBundleView> bundles, Integer nextBefore) {

        static ResponseTimeKindView from(ResponseTimeKindBundles view) {
            return new ResponseTimeKindView(view.kind(), view.awaitingResults(), view.bundles().stream().map(ResponseTimeBundleView::from).toList(), view.nextBefore());
        }
    }

    public record ResponseTimeBundleView(
        int number,
        int count,
        LocalDate firstDate,
        LocalDate lastDate,
        int failed,
        int cancelled,
        ResponseTimeMetricView firstDisplay,
        ResponseTimeMetricView firstAnswer,
        ResponseTimeMetricView completed,
        Long prepMedianMs,
        int waitCount,
        Long waitMedianMs,
        ResponseTimeRoundTripView roundTrips) {

        static ResponseTimeBundleView from(ResponseTimeBundle bundle) {
            return new ResponseTimeBundleView(bundle.number(), bundle.count(), bundle.firstDate(), bundle.lastDate(), bundle.failed(),
                bundle.cancelled(), ResponseTimeMetricView.from(bundle.firstDisplay()), ResponseTimeMetricView.from(bundle.firstAnswer()),
                ResponseTimeMetricView.from(bundle.completed()), bundle.prepMedianMs(), bundle.waitCount(), bundle.waitMedianMs(),
                ResponseTimeRoundTripView.from(bundle.roundTrips()));
        }
    }

    public record ResponseTimeMetricView(Long medianMs, Long p90Ms, int count) {

        static ResponseTimeMetricView from(ResponseTimeMetric metric) {
            return new ResponseTimeMetricView(metric.median(), metric.p90(), metric.count());
        }
    }

    public record ResponseTimeRoundTripView(
        Long perRunMedian,
        Long durationMedianMs,
        Double cacheReadRatio,
        int missingRuns,
        int cacheUnknownCalls,
        Long toolTimeMedianMs,
        Integer toolTimeUnknownCalls,
        Integer describeRoundTrips) {

        static ResponseTimeRoundTripView from(ResponseTimeRoundTrips summary) {
            return new ResponseTimeRoundTripView(summary.perRunMedian(), summary.durationMedianMs(), summary.cacheReadRatio(), summary.missingRuns(),
                summary.cacheUnknownCalls(), summary.toolTimeMedianMs(), summary.toolTimeUnknownCalls(), summary.describeRoundTrips());
        }
    }
}
