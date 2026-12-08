package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.runtime.domain.KeptTabDetail;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 답이 쓴 도구나 도우미 한 가지다. 작업 과정의 접힌 줄이 종류를 잇는 데 쓴다(docs/features/chat/app-shell/design.md 「작업 과정의 이름」).
 *
 * @param kind {@code TOOL} 이나 {@code SUBAGENT}
 * @param toolName 도구의 등록 이름. 도우미는 null
 * @param connector 플러그인 도구의 서비스 이름과 도구 제목. 플러그인 도구가 아니거나 찾지 못했으면 null
 * @param site 「내 브라우저」 도구면 그 도구가 마지막으로 다룬 사이트 이름. 끝난 브라우저 카드가 이름을 보인다. 그 밖이면 null
 * @param tabId {@code browser_tab_keep} 이면 마지막으로 남긴 탭의 번호. 답 아래 「열어 둔 탭」 카드가 그 탭을 연다(browser-lock 설계 「PR2 화면과 API」). 그 밖이면
 * null
 */
public record ActivityUse(String kind, String toolName, ConnectorToolName connector, String site, String tabId) {

    public ActivityUse(String kind, String toolName, ConnectorToolName connector, String site) {
        this(kind, toolName, connector, site, null);
    }


    public static final String TOOL = "TOOL";
    public static final String SUBAGENT = "SUBAGENT";


    private record Mark(Instant at, long executionId, int sequence, ActivityUse use) {
    }


    /**
     * 실행 트리 하나의 사건에서 쓴 도구와 도우미를 처음 쓴 차례로 고른다. 차례는 사건의 때, 실행 번호, 순번 순이다.
     * 자식 실행은 첫 사건의 때에 도우미 한 줄이다. 플러그인 이름은 붙이지 않는다. 부르는 쪽이 답 전체의 도구 이름을 한 번에 찾는다.
     */
    public static List<ActivityUse> firstUses(
        Long rootId, List<AgentExecution> tree, Map<Long, List<ExecutionEvent>> eventsByExecution) {
        List<Mark> marks = new ArrayList<>();
        for (AgentExecution execution : tree) {
            List<ExecutionEvent> events = eventsByExecution.getOrDefault(execution.id(), List.of());
            if (!rootId.equals(execution.id()) && !events.isEmpty()) {
                ExecutionEvent first = events.getFirst();
                marks.add(new Mark(first.occurredAt(), execution.id(), Integer.MIN_VALUE, subagent()));
            }
            for (ExecutionEvent event : events) {
                ActivityUse use = event.eventType().isTool()
                    ? new ActivityUse(TOOL, nameOf(event), null, siteOf(event), KeptTabDetail.tabId(nameOf(event), event.detail()).orElse(null))
                    : event.eventType() == ExecutionEventType.SUBAGENT_STARTED ? subagent() : null;
                if (use != null) {
                    marks.add(new Mark(event.occurredAt(), execution.id(), event.sequence(), use));
                }
            }
        }
        marks.sort(Comparator.comparing(Mark::at, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingLong(Mark::executionId)
            .thenComparingInt(Mark::sequence));
        Map<String, ActivityUse> distinct = new LinkedHashMap<>();
        for (Mark mark : marks) {
            String key = mark.use().kind() + ":" + mark.use().toolName();
            ActivityUse first = distinct.putIfAbsent(key, mark.use());
            if (mark.use().site() != null) {
                // 차례는 처음 쓴 때로 두고, 사이트는 답 전체에서 마지막으로 다룬 것 하나만 그 도구 줄에 둔다.
                distinct.replaceAll((k, use) -> use.site() == null ? use : use.withSite(null));
                ActivityUse base = first == null ? mark.use() : first;
                distinct.put(key, base.withSite(mark.use().site()));
            }
            if (mark.use().tabId() != null) {
                distinct.put(key, distinct.get(key).withTabId(mark.use().tabId()));
            }
        }
        return List.copyOf(distinct.values());
    }


    /** 다리 도구({@code tool_call}) 줄은 plugin 기록이 본 실제 도구 이름이다. 진행 중 작업 과정과 같은 이름이다. */
    private static String nameOf(ExecutionEvent event) {
        return event.calledToolName() != null ? event.calledToolName() : event.toolName();
    }


    /** 그 도구 사건이 적은 사이트 이름이다. 「내 브라우저」 도구의 끝 사건만 {@code detail} 에 사이트를 둔다. */
    private static String siteOf(ExecutionEvent event) {
        return WithheldToolContent.browser(nameOf(event)) && event.detail() != null && !event.detail().isBlank()
            ? KeptTabDetail.shown(nameOf(event), event.detail()) : null;
    }


    private ActivityUse withSite(String value) {
        return new ActivityUse(kind, toolName, connector, value, tabId);
    }


    private ActivityUse withTabId(String value) {
        return new ActivityUse(kind, toolName, connector, site, value);
    }


    /** 플러그인 서비스 이름과 도구 제목을 붙인다. */
    public ActivityUse withConnector(ConnectorToolName name) {
        return new ActivityUse(kind, toolName, name, site, tabId);
    }


    private static ActivityUse subagent() {
        return new ActivityUse(SUBAGENT, null, null, null);
    }
}
