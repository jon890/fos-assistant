package com.bifos.assistant.quality.browserguide.domain;

import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 실행 하나가 첫 화면 도구 호출 전에 브라우저 공통 요령을 읽었는지 정하는 순수 함수다({@code docs/features/browser/browser-playbook/design.md} 의
 * 「읽은 비율」). 관리자 집계와 평가 문항 판정이 이 함수 하나를 부른다.
 *
 * <p>중계 도구로 부른 호출은 시작 사건의 이름이 {@code tool_call} 이고 실제 이름은 완료 사건에만 있다. 그래서 시작과 완료를 호출 번호와 도구 이름으로
 * 짝지어 호출마다 실제 이름과 시작 순번을 얻는다. 같은 호출 번호가 여럿이면 먼저 시작한 사건부터 짝짓는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserGuideJudge {

    /** Control Plane 도구가 Hermes 에서 갖는 이름의 앞머리다. */
    public static final String TOOL_PREFIX = "mcp__fos_assistant__";
    /** 중계 도구의 시작 사건 이름이다. 실행 사건의 {@code ExecutionEvent.BRIDGE_TOOL} 과 같다. */
    public static final String BRIDGE_TOOL = "tool_call";
    /** 공통 요령을 읽는 작업 지식 읽기 도구의 이름이다. */
    private static final String READ_TOOL = "task_knowledge_read";


    /**
     * @param events 그 실행의 도구 시작과 완료 사건. 순서는 상관없다
     * @param reads 그 실행에서 공통 요령 본문을 읽은 기록 줄
     * @param earlierTurnRead 그 실행이 대화의 루트 turn 이고 같은 대화의 앞 루트 turn 이 이미 읽었는가. 예약 작업, 먼저 살펴보기, 맡은 에이전트의 실행은
     * 거짓을 준다
     */
    public static BrowserGuideVerdict judge(List<GuideToolEvent> events, List<GuideRead> reads, boolean earlierTurnRead) {
        List<Call> calls = calls(events);
        Call firstScreen = calls.stream().filter(call -> screen(call.name())).findFirst().orElse(null);
        if (firstScreen == null) {
            return BrowserGuideVerdict.NOT_COUNTED;
        }
        List<ReadAt> readAts = reads.stream().map(read -> readAt(read, calls)).toList();
        Set<Integer> readSequences = readAts.stream().map(ReadAt::call).filter(Objects::nonNull).map(Call::sequence).collect(Collectors.toSet());
        // 실제 이름을 모르는 중계 호출도 화면 도구였을 수 있다. 그런 호출보다도 앞에 읽었으면 먼저 읽은 것이 확실하고, 이름을 아는 첫 화면 도구보다도 뒤에
        // 읽었으면 건너뛴 것이 확실하다. 그 사이에 읽었을 때만 첫 화면 도구를 확정하지 못해 판정 불가다. 읽기 줄과 짝지은 호출은 읽기 자신이라 후보에서 뺀다
        Call firstPossible = calls.stream()
            .filter(call -> (call.name() == null && !readSequences.contains(call.sequence())) || screen(call.name()))
            .findFirst().orElseThrow();
        if (earlierTurnRead || readAts.stream().anyMatch(read -> read.before(firstPossible))) {
            return BrowserGuideVerdict.READ_FIRST;
        }
        return readAts.stream().anyMatch(read -> read.before(firstScreen)) ? BrowserGuideVerdict.UNDECIDED : BrowserGuideVerdict.SKIPPED;
    }


    /** 이름이 화면 도구인가. Control Plane 앞머리가 붙은 이름과 중계 기록의 맨 이름을 함께 받는다. */
    public static boolean screen(String name) {
        return name != null && BrowserScreenTools.NAMES.stream().anyMatch(tool -> name.equals(TOOL_PREFIX + tool) || name.equals(tool));
    }


    /**
     * 읽기 줄을 그 읽기 호출과 짝짓는다. 같은 호출 번호를 다른 도구가 다시 썼을 수 있어 읽기 도구이거나 이름을 모르는 호출만 고른다. 그런 호출이 여럿이면
     * 줄을 남긴 시각보다 늦지 않게 시작한 것 가운데 가장 늦은 것을 고르고, 시각으로도 가리지 못하면 가장 늦은 것을 고른다. 먼저 읽었다고 잘못 세지 않으려는 것이다.
     */
    private static ReadAt readAt(GuideRead read, List<Call> calls) {
        List<Call> candidates = read.toolCallId() == null ? List.of() : calls.stream()
            .filter(call -> read.toolCallId().equals(call.toolCallId()) && (call.name() == null || readTool(call.name()))).toList();
        Call chosen = candidates.stream()
            .filter(call -> read.recordedAt() == null || call.occurredAt() == null || !call.occurredAt().isAfter(read.recordedAt()))
            .reduce((first, second) -> second)
            .orElse(candidates.isEmpty() ? null : candidates.getLast());
        return new ReadAt(chosen, read.recordedAt());
    }


    private static boolean readTool(String name) {
        return name.equals(TOOL_PREFIX + READ_TOOL) || name.equals(READ_TOOL);
    }


    /** 시작 사건마다 실제 이름을 붙인 호출 목록이다. 시작 순번 차례다. 중계 호출의 실제 이름을 모르면 이름이 null 이다. */
    private static List<Call> calls(List<GuideToolEvent> events) {
        List<GuideToolEvent> ordered = events.stream().sorted(Comparator.comparingInt(GuideToolEvent::sequence)).toList();
        Map<String, Deque<GuideToolEvent>> completions = new HashMap<>();
        for (GuideToolEvent event : ordered) {
            if (!event.started() && event.toolCallId() != null) {
                completions.computeIfAbsent(event.toolCallId() + "\n" + event.toolName(), key -> new ArrayDeque<>()).add(event);
            }
        }
        List<Call> calls = new ArrayList<>();
        for (GuideToolEvent start : ordered) {
            if (!start.started()) {
                continue;
            }
            GuideToolEvent completion = start.toolCallId() == null ? null
                : Optional.ofNullable(completions.get(start.toolCallId() + "\n" + start.toolName())).map(Deque::poll).orElse(null);
            String name = start.toolName();
            if (BRIDGE_TOOL.equals(name)) {
                name = completion == null ? null : completion.calledToolName();
            }
            calls.add(new Call(start.sequence(), name, start.toolCallId(), start.occurredAt()));
        }
        return calls;
    }


    private record Call(int sequence, String name, String toolCallId, Instant occurredAt) {
    }

    /** 읽기 줄 하나와 짝지은 읽기 호출이다. 호출을 찾지 못하면 줄을 남긴 시각으로 비교한다. */
    private record ReadAt(Call call, Instant recordedAt) {

        boolean before(Call screen) {
            if (call != null) {
                return call.sequence() < screen.sequence();
            }
            return recordedAt != null && screen.occurredAt() != null && recordedAt.isBefore(screen.occurredAt());
        }
    }
}
