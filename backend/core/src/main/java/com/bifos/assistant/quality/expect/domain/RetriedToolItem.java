package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;

/** 실패한 호출 뒤에 같은 도구를 다시 불러 성공했는지 본다. 도구 사건은 루트와 위임 자식을 섞어 사건 번호 순으로 받는다. */
public final class RetriedToolItem extends TextsItem {

    public RetriedToolItem() {
        super(ExpectKeys.TOOLS_RETRIED);
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        return expected.stream().filter(tool -> !retried(tool, source.conversation().tools())).map(tool -> "NOT_RETRIED:" + tool).toList();
    }


    private static boolean retried(String tool, List<ToolObservation> tools) {
        return tools.stream().filter(call -> tool.equals(ToolNames.of(call.toolName())))
            .dropWhile(call -> !call.failed())
            .anyMatch(call -> !call.failed());
    }
}
