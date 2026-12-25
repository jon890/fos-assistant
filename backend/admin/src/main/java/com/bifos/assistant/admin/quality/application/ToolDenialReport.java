package com.bifos.assistant.admin.quality.application;

import com.bifos.assistant.admin.quality.application.dto.ToolDenialReportView;
import com.bifos.assistant.connector.action.application.ConnectorDenials;
import com.bifos.assistant.connector.action.application.dto.DeniedToolCount;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 서버가 거절한 플러그인 도구 호출을 까닭으로 묶어 많은 것부터 낸다. 세는 일은 {@link ConnectorDenials} 가 하고 여기는 묶기만 한다. */
@Service
@RequiredArgsConstructor
public class ToolDenialReport {

    private final ConnectorDenials denials;
    private final PurchaseTaskFacts facts;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /** 서비스 시간대의 오늘을 포함한 최근 {@code days} 일의 값이다. 수가 같으면 이름 차례로 늘 같은 자리에 둔다. */
    public ToolDenialReportView report(int days) {
        ZoneId zone = serviceTime.zone();
        Instant since = clock.instant().atZone(zone).toLocalDate().minusDays(days - 1L).atStartOfDay(zone).toInstant();
        List<DeniedToolCount> rows = denials.since(since);
        Map<String, String> titles = rows.stream().map(DeniedToolCount::connectorId).distinct()
            .collect(Collectors.toMap(Function.identity(), id -> facts.titleOf(id).orElse(id)));
        List<ToolDenialReportView.Reason> reasons = rows.stream().collect(Collectors.groupingBy(DeniedToolCount::reason))
            .entrySet().stream().map(entry -> reason(entry.getKey(), entry.getValue(), titles))
            .sorted(Comparator.comparingLong(ToolDenialReportView.Reason::count).reversed()
                .thenComparing(ToolDenialReportView.Reason::reason))
            .toList();
        return new ToolDenialReportView(days, sum(rows), reasons);
    }


    private static ToolDenialReportView.Reason reason(ActionDenyReason reason, List<DeniedToolCount> rows, Map<String, String> titles) {
        List<ToolDenialReportView.Tool> tools = rows.stream()
            .sorted(Comparator.comparingLong(DeniedToolCount::count).reversed()
                .thenComparing(DeniedToolCount::connectorId).thenComparing(DeniedToolCount::tool))
            .map(row -> new ToolDenialReportView.Tool(row.connectorId(), titles.get(row.connectorId()), row.tool(), row.count()))
            .toList();
        return new ToolDenialReportView.Reason(reason, sum(rows), tools);
    }


    private static long sum(List<DeniedToolCount> rows) {
        return rows.stream().mapToLong(DeniedToolCount::count).sum();
    }
}
