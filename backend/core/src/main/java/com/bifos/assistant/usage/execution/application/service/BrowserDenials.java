package com.bifos.assistant.usage.execution.application.service;

import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.application.dto.BrowserDeniedCount;
import com.bifos.assistant.usage.execution.infra.projection.BrowserDenialRow;
import com.bifos.assistant.usage.execution.infra.repository.BrowserDenialRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 서버가 거절한 화면 도구 호출을 실행 기록에서 센다. 새로 저장하지 않는다. 거절은 실패한 화면 도구 완료 줄의 오류 요약이 정해 둔 코드인 것이다.
 * 접속 실패나 시간 초과처럼 다른 실패는 오류 요약이 가린 고정 글이라 코드의 모양이 아니고, 세지도 내보내지도 않는다. 코드를 남기지 않는 거절과 대화를
 * 지워 요약이 빈 줄은 들지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BrowserDenials {

    private static final List<String> TOOL_NAMES = WithheldToolContent.BROWSER_TOOLS.stream()
        .flatMap(tool -> Stream.of(tool.wire(), tool.runName())).toList();

    private final BrowserDenialRepository events;


    /** 그 시각부터 시작한 실행의 거절을 까닭과 도구마다 센 것이다. 모든 그룹을 합치고 평가 전용 사용자의 실행은 뺀다. 차례는 정하지 않는다. */
    public List<BrowserDeniedCount> since(Instant since) {
        Map<Denial, Long> counts = events.failedSince(since, TOOL_NAMES).stream()
            .filter(row -> BrowserToolSites.isRuleCode(row.summary()))
            .collect(Collectors.groupingBy(BrowserDenials::denial, Collectors.summingLong(BrowserDenialRow::count)));
        return counts.entrySet().stream()
            .map(entry -> new BrowserDeniedCount(entry.getKey().reason(), entry.getKey().tool(), entry.getValue())).toList();
    }


    /** 맨 이름과 서버 이름이 앞에 붙은 이름을 같은 도구로 센다. */
    private static Denial denial(BrowserDenialRow row) {
        String name = row.toolName();
        return new Denial(row.summary(), name.startsWith(McpToolName.RUN_PREFIX) ? name.substring(McpToolName.RUN_PREFIX.length()) : name);
    }


    private record Denial(String reason, String tool) {
    }
}
