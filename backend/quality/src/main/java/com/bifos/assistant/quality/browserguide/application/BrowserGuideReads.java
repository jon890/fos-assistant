package com.bifos.assistant.quality.browserguide.application;

import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.quality.browserguide.application.dto.JudgedRun;
import com.bifos.assistant.quality.browserguide.domain.BrowserGuideJudge;
import com.bifos.assistant.quality.browserguide.domain.GuideRead;
import com.bifos.assistant.quality.browserguide.domain.GuideToolEvent;
import com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict;
import com.bifos.assistant.quality.browserguide.infra.repository.BrowserGuideRepository;
import com.bifos.assistant.quality.browserguide.infra.projection.FirstTurnReadRow;
import com.bifos.assistant.quality.browserguide.infra.projection.GuideReadRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 기록으로 브라우저 공통 요령을 먼저 읽었는지 판정한다({@code docs/features/browser/browser-playbook/design.md} 의 「읽은 비율」). 판정 결과를
 * 저장하지 않고 부를 때마다 센다. 관리자 집계와 평가 문항이 같은 판정을 쓴다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BrowserGuideReads {

    /** 한 번에 읽을 실행 수다. {@code in} 목록이 너무 길어지지 않게 나눈다. */
    private static final int CHUNK = 500;

    private final BrowserGuideRepository runs;
    private final ExecutionEventRepository events;
    private final ServicePlaybooks playbooks;


    /** 기간 안에 시작해 화면 도구를 쓴 실행마다의 판정이다. 평가 전용 사용자의 실행과 세지 않는 실행은 빠진다. */
    public List<JudgedRun> judgedSince(Instant since) {
        List<String> names = BrowserScreenTools.NAMES.stream()
            .flatMap(name -> Stream.of(name, BrowserGuideJudge.TOOL_PREFIX + name)).toList();
        List<AgentExecution> found = runs.screenRunsSince(since, names);
        Map<Long, BrowserGuideVerdict> verdicts = judge(found);
        return found.stream().filter(run -> verdicts.get(run.id()) != BrowserGuideVerdict.NOT_COUNTED)
            .map(run -> new JudgedRun(run.startedAt(), verdicts.get(run.id()))).toList();
    }


    /** 그 실행들의 판정이다. 화면 도구를 쓰지 않은 실행은 {@link BrowserGuideVerdict#NOT_COUNTED} 다. */
    public Map<Long, BrowserGuideVerdict> judge(Collection<AgentExecution> executions) {
        Map<Long, BrowserGuideVerdict> result = new LinkedHashMap<>();
        if (executions.isEmpty()) {
            return result;
        }
        String prefix = guidePrefix();
        List<AgentExecution> all = List.copyOf(executions);
        Map<Long, Instant> firstTurnReads = prefix == null ? Map.of() : firstTurnReads(all, prefix);
        for (int start = 0; start < all.size(); start += CHUNK) {
            List<AgentExecution> chunk = all.subList(start, Math.min(all.size(), start + CHUNK));
            List<Long> ids = chunk.stream().map(AgentExecution::id).toList();
            Map<Long, List<GuideToolEvent>> toolEvents = new HashMap<>();
            for (ExecutionEvent event : events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(ids)) {
                if (event.eventType() == ExecutionEventType.TOOL_STARTED || event.eventType() == ExecutionEventType.TOOL_COMPLETED) {
                    toolEvents.computeIfAbsent(event.executionId(), id -> new ArrayList<>()).add(new GuideToolEvent(event.sequence(),
                        event.eventType() == ExecutionEventType.TOOL_STARTED, event.toolName(), event.calledToolName(), event.toolCallId(),
                        event.occurredAt()));
                }
            }
            Map<Long, List<GuideRead>> reads = new HashMap<>();
            if (prefix != null) {
                for (GuideReadRow row : runs.guideReads(ids, prefix)) {
                    reads.computeIfAbsent(row.executionId(), id -> new ArrayList<>()).add(new GuideRead(row.toolCallId(), row.createdAt()));
                }
            }
            for (AgentExecution execution : chunk) {
                Instant firstRead = turn(execution) ? firstTurnReads.get(execution.conversationId()) : null;
                boolean earlier = firstRead != null && firstRead.isBefore(execution.startedAt());
                result.put(execution.id(), BrowserGuideJudge.judge(toolEvents.getOrDefault(execution.id(), List.of()),
                    reads.getOrDefault(execution.id(), List.of()), earlier));
            }
        }
        return result;
    }


    /**
     * 대화의 루트 turn 인가. 예약 작업, 먼저 살펴보기, 맡은 에이전트의 실행은 앞 실행이 읽은 글을 받지 못하므로 같은 대화의 앞 turn 을 쓰지 않는다
     * ({@code docs/features/browser/browser-playbook/spec.md} 의 DECISION13).
     */
    private static boolean turn(AgentExecution execution) {
        return execution.conversationId() != null && execution.rootExecutionId() == null && execution.subtaskId() == null
            && !execution.unattended();
    }


    private Map<Long, Instant> firstTurnReads(List<AgentExecution> executions, String prefix) {
        List<Long> conversations = executions.stream().filter(BrowserGuideReads::turn).map(AgentExecution::conversationId)
            .filter(Objects::nonNull).distinct().toList();
        Map<Long, Instant> first = new HashMap<>();
        for (int start = 0; start < conversations.size(); start += CHUNK) {
            for (FirstTurnReadRow row : runs.firstTurnReads(conversations.subList(start, Math.min(conversations.size(), start + CHUNK)), prefix)) {
                first.put(row.conversationId(), row.startedAt());
            }
        }
        return first;
    }


    /** 공통 요령 본문 읽기 참조를 찾는 {@code like} 글이다({@code file:<번호>#all@} 로 시작). 공통 요령이 없으면 null 이다. */
    private String guidePrefix() {
        return playbooks.find(PlaybookFormat.COMMON).map(site -> site.files().get(PlaybookFormat.MAIN))
            .map(file -> file.ref(PlaybookFormat.ALL) + "@%").orElse(null);
    }
}
