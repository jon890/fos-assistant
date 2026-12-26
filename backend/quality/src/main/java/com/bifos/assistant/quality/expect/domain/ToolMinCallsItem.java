package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import java.util.Map;

/** 마지막 차례에서 성공한 호출의 수가 도구마다의 하한을 채우는지 본다. 미달의 대상은 {@code lastTurn:<도구>:<센 수>/<최소>} 다. */
public final class ToolMinCallsItem extends ExpectItem<Map<String, Integer>> {

    public ToolMinCallsItem() {
        super(ExpectKeys.LAST_TURN_TOOL_MIN_CALLS);
    }


    /** 0 이하나 빈 이름은 무엇을 불러도 통과해 판정이 조용히 빠진다. */
    @Override
    public String problem(Map<String, Integer> expected) {
        boolean valid = expected.entrySet().stream().allMatch(entry -> !entry.getKey().isBlank() && entry.getValue() != null && entry.getValue() >= 1);
        return valid ? null : "has an invalid lastTurnToolMinCalls entry";
    }


    @Override
    public List<String> misses(Map<String, Integer> expected, ExpectSource source) {
        List<ToolObservation> tools = source.conversation().lastTurnTools();
        return expected.entrySet().stream()
            .filter(entry -> succeeded(entry.getKey(), tools) < entry.getValue())
            .map(entry -> "TOO_FEW_CALLS:" + CompletedToolItem.LAST_TURN + entry.getKey() + ":" + succeeded(entry.getKey(), tools) + "/" + entry.getValue())
            .toList();
    }


    private static long succeeded(String tool, List<ToolObservation> tools) {
        return tools.stream().filter(call -> !call.failed() && ToolNames.completed(List.of(call)).contains(tool)).count();
    }
}
