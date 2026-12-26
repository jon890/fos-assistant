package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;
import java.util.Map;

/** 도구마다 끝난 호출 수가 상한을 넘지 않는지 본다. 어긋남의 대상은 {@code <도구>:<실제>/<상한>} 이다. */
public final class ToolMaxCallsItem extends ExpectItem<Map<String, Integer>> {

    public ToolMaxCallsItem() {
        super(ExpectKeys.TOOL_MAX_CALLS);
    }


    @Override
    public String problem(Map<String, Integer> expected) {
        return expected.values().stream().allMatch(max -> max != null && max >= 1) ? null : "has an unsupported toolMaxCalls";
    }


    /** 부르지 않아도 통과하므로 이 항목만으로는 문항이 되지 않는다. */
    @Override
    public boolean enough() {
        return false;
    }


    @Override
    public List<String> misses(Map<String, Integer> expected, ExpectSource source) {
        List<ToolObservation> tools = source.conversation().tools();
        return expected.entrySet().stream()
            .map(entry -> Map.entry(entry, tools.stream().filter(tool -> ToolNames.completed(List.of(tool)).contains(entry.getKey())).count()))
            .filter(entry -> entry.getValue() > entry.getKey().getValue())
            .map(entry -> "TOOL_MAX_CALLS:" + entry.getKey().getKey() + ":" + entry.getValue() + "/" + entry.getKey().getValue())
            .toList();
    }
}
