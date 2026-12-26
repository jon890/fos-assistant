package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;

/**
 * 실패로 끝난 호출이 하나도 없는지 본다. 다른 호출이 성공했어도 미달이다. 도구 이름이나, 그 서버의 도구 전체를 뜻하는 {@code mcp__<서버>__} 를 적는다.
 */
public final class NoFailedToolItem extends TextsItem {

    /** 이렇게 끝나는 항목은 서버 하나의 도구 전체다. */
    private static final String SERVER_END = "__";


    public NoFailedToolItem() {
        super(ExpectKeys.NO_FAILED_TOOLS);
    }


    /** 부르지 않아도 통과하므로 이 항목만으로는 문항이 되지 않는다. */
    @Override
    public boolean enough() {
        return false;
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        return source.conversation().tools().stream().filter(ToolObservation::failed).map(tool -> ToolNames.of(tool.toolName()))
            .filter(name -> name != null && expected.stream().anyMatch(item -> covers(item, name)))
            .distinct().map(name -> "FAILED_TOOL:" + name).toList();
    }


    private static boolean covers(String item, String name) {
        return item.endsWith(SERVER_END) ? name.startsWith(item) : name.equals(item);
    }
}
