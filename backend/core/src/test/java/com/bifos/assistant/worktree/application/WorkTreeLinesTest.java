package com.bifos.assistant.worktree.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeNow;
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 작업 하나를 비서에게 주는 한 줄로 옮길 때 API 의 글자를 읽는 규칙을 고정한다(docs/features/agent/work-tree/design.md 의 「지금 단계」). */
class WorkTreeLinesTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @DisplayName("넘기기 줄은 로그인과 연결만 따로 적고, 모르는 종류와 비어 있는 종류는 그 밖의 넘기기와 같은 말로 적는다")
    @CsvSource({
        "login, 네이버(로그인할 일): 로그인을 기다린다",
        "connection, 네이버(연결할 일): 서비스 연결을 기다린다",
        "payment, 네이버(내 브라우저에서 할 일): 사용자가 내 브라우저에서 할 일을 기다린다",
        "later_kind, 네이버(내 브라우저에서 할 일): 사용자가 내 브라우저에서 할 일을 기다린다",
        ", 네이버(내 브라우저에서 할 일): 사용자가 내 브라우저에서 할 일을 기다린다"})
    void handoffLine(String need, String expected) {
        WorkTreeNow now = new WorkTreeNow(WorkTreeWaitView.HANDOFF, need, null, null, null, null, null, null, false, null);
        WorkTreeItem item = new WorkTreeItem("handoff:1", WorkTreeKindView.HANDOFF, WorkTreeColumnView.WAITING, "네이버", null, null, now,
            List.of(), null, false, false, List.of(), null);

        assertThat(WorkTreeLines.text(item, ZoneOffset.UTC)).isEqualTo("- [대기] " + expected + " key=handoff:1");
    }
}
