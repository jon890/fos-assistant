package com.bifos.assistant.quality.browserguide;

import static com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict.NOT_COUNTED;
import static com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict.READ_FIRST;
import static com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict.SKIPPED;
import static com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict.UNDECIDED;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.browserguide.domain.BrowserGuideJudge;
import com.bifos.assistant.quality.browserguide.domain.GuideRead;
import com.bifos.assistant.quality.browserguide.domain.GuideToolEvent;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserGuideJudgeTest {

    private static final String READ_TOOL = "mcp__fos_assistant__task_knowledge_read";
    private static final String PAGE_READ = "mcp__fos_assistant__browser_page_read";
    private static final Instant T0 = Instant.parse("2026-12-07T00:00:00Z");


    private static GuideToolEvent start(int sequence, String tool, String callId) {
        return new GuideToolEvent(sequence, true, tool, null, callId, T0.plusSeconds(sequence));
    }


    private static GuideToolEvent done(int sequence, String tool, String called, String callId) {
        return new GuideToolEvent(sequence, false, tool, called, callId, T0.plusSeconds(sequence));
    }


    private static GuideRead read(String callId) {
        return new GuideRead(callId, null);
    }


    @Test
    @DisplayName("같은 실행에서 첫 화면 도구 전에 공통 요령을 읽으면 먼저 읽음, 뒤에 읽으면 건너뜀이다")
    void sameRunOrder() {
        var before = List.of(start(1, READ_TOOL, "r"), done(2, READ_TOOL, null, "r"), start(3, PAGE_READ, "p"), done(4, PAGE_READ, null, "p"));
        var after = List.of(start(1, PAGE_READ, "p"), done(2, PAGE_READ, null, "p"), start(3, READ_TOOL, "r"), done(4, READ_TOOL, null, "r"));

        assertThat(BrowserGuideJudge.judge(before, List.of(read("r")), false)).isEqualTo(READ_FIRST);
        assertThat(BrowserGuideJudge.judge(after, List.of(read("r")), false)).isEqualTo(SKIPPED);
        assertThat(BrowserGuideJudge.judge(after, List.of(), false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("같은 대화의 앞 turn 이 읽었으면 이 실행이 읽지 않아도 먼저 읽음이다")
    void earlierTurnRead() {
        var events = List.of(start(1, PAGE_READ, "p"), done(2, PAGE_READ, null, "p"));

        assertThat(BrowserGuideJudge.judge(events, List.of(), true)).isEqualTo(READ_FIRST);
    }


    @Test
    @DisplayName("탭 목록과 탭 닫기만 쓰거나 브라우저 도구를 쓰지 않은 실행은 세지 않는다")
    void notCounted() {
        var tabsOnly = List.of(start(1, "mcp__fos_assistant__browser_tabs", "a"), done(2, "mcp__fos_assistant__browser_tabs", null, "a"),
            start(3, "mcp__fos_assistant__browser_tab_close", "b"), done(4, "mcp__fos_assistant__browser_tab_close", null, "b"));

        assertThat(BrowserGuideJudge.judge(tabsOnly, List.of(), false)).isEqualTo(NOT_COUNTED);
        assertThat(BrowserGuideJudge.judge(List.of(start(1, "web_search", "w")), List.of(), false)).isEqualTo(NOT_COUNTED);
    }


    @Test
    @DisplayName("중계 도구로 부른 읽기와 화면 도구는 완료 사건의 실제 이름으로 짝지어 판정한다")
    void bridgedCalls() {
        var events = List.of(start(1, "tool_call", "x"), done(2, "tool_call", READ_TOOL, "x"),
            start(3, "tool_call", "y"), done(4, "tool_call", "browser_page_click", "y"));

        assertThat(BrowserGuideJudge.judge(events, List.of(read("x")), false)).isEqualTo(READ_FIRST);
        assertThat(BrowserGuideJudge.judge(events, List.of(), false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("완료 사건이 없거나 실제 이름이 없는 중계 호출이 첫 화면 도구 앞에 있으면 그 사이에 읽은 실행만 판정 불가다")
    void unknownBridgeBeforeScreen() {
        var noCompletion = List.of(start(1, "tool_call", "u"), start(2, READ_TOOL, "r"), done(3, READ_TOOL, null, "r"),
            start(4, PAGE_READ, "p"), done(5, PAGE_READ, null, "p"));
        var noName = List.of(start(1, "tool_call", "u"), done(2, "tool_call", null, "u"), start(3, READ_TOOL, "r"),
            done(4, READ_TOOL, null, "r"), start(5, PAGE_READ, "p"));
        var readFirst = List.of(start(1, READ_TOOL, "r"), done(2, READ_TOOL, null, "r"), start(3, "tool_call", "u"),
            start(4, PAGE_READ, "p"));

        assertThat(BrowserGuideJudge.judge(noCompletion, List.of(read("r")), false)).isEqualTo(UNDECIDED);
        assertThat(BrowserGuideJudge.judge(noName, List.of(read("r")), false)).isEqualTo(UNDECIDED);
        assertThat(BrowserGuideJudge.judge(noName, List.of(), false)).isEqualTo(SKIPPED);
        assertThat(BrowserGuideJudge.judge(readFirst, List.of(read("r")), false)).isEqualTo(READ_FIRST);
    }


    @Test
    @DisplayName("공통 요령 읽기 자체가 실제 이름 없는 중계 호출이어도 읽기 줄의 호출 번호로 알아보고 먼저 읽음으로 센다")
    void unnamedBridgeRead() {
        var events = List.of(start(1, "tool_call", "x"), start(2, PAGE_READ, "p"), done(3, PAGE_READ, null, "p"));

        assertThat(BrowserGuideJudge.judge(events, List.of(read("x")), false)).isEqualTo(READ_FIRST);
    }


    @Test
    @DisplayName("다른 도구가 먼저 쓴 호출 번호를 화면 도구 뒤의 읽기가 다시 쓰면 그 앞 호출을 읽기로 보지 않고 건너뜀으로 센다")
    void reusedCallIdByOtherTool() {
        var events = List.of(start(1, "web_search", "x"), done(2, "web_search", null, "x"), start(3, PAGE_READ, "p"),
            done(4, PAGE_READ, null, "p"), start(5, READ_TOOL, "x"), done(6, READ_TOOL, null, "x"));

        assertThat(BrowserGuideJudge.judge(events, List.of(read("x")), false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("같은 호출 번호의 이름 모르는 중계 호출이 여럿이면 읽기 줄을 남긴 시각보다 늦지 않은 가장 늦은 호출을 읽기로 본다")
    void ambiguousBridgeReadUsesRecordedTime() {
        var events = List.of(start(1, "tool_call", "x"), start(3, PAGE_READ, "p"), done(4, PAGE_READ, null, "p"), start(5, "tool_call", "x"));

        assertThat(BrowserGuideJudge.judge(events, List.of(new GuideRead("x", T0.plusSeconds(2))), false)).isEqualTo(READ_FIRST);
        assertThat(BrowserGuideJudge.judge(events, List.of(new GuideRead("x", T0.plusSeconds(6))), false)).isEqualTo(SKIPPED);
        assertThat(BrowserGuideJudge.judge(events, List.of(read("x")), false)).isEqualTo(SKIPPED);
    }


    @Test
    @DisplayName("이름을 모르는 중계 호출이 첫 화면 도구 뒤에만 있으면 판정에 영향이 없다")
    void unknownBridgeAfterScreen() {
        var events = List.of(start(1, READ_TOOL, "r"), done(2, READ_TOOL, null, "r"), start(3, PAGE_READ, "p"), done(4, PAGE_READ, null, "p"),
            start(5, "tool_call", "u"));

        assertThat(BrowserGuideJudge.judge(events, List.of(read("r")), false)).isEqualTo(READ_FIRST);
    }


    @Test
    @DisplayName("같은 호출 번호가 여럿이면 먼저 시작한 사건부터 완료 사건과 짝짓는다")
    void reusedCallIds() {
        var events = List.of(start(1, "tool_call", "same"), start(2, "tool_call", "same"),
            done(3, "tool_call", READ_TOOL, "same"), done(4, "tool_call", "mcp__fos_assistant__browser_page_open", "same"));

        // 첫 시작은 읽기, 둘째 시작은 탭 열기다. 읽기 줄의 호출 번호가 같아 첫 시작 사건으로 찾는다
        assertThat(BrowserGuideJudge.judge(events, List.of(read("same")), false)).isEqualTo(READ_FIRST);
    }


    @Test
    @DisplayName("읽기 호출 사건을 찾지 못하면 읽기 줄의 시각과 첫 화면 도구의 시작 시각으로 비교한다")
    void fallsBackToTime() {
        var events = List.of(start(10, PAGE_READ, "p"));

        assertThat(BrowserGuideJudge.judge(events, List.of(new GuideRead("missing", T0.plusSeconds(5))), false)).isEqualTo(READ_FIRST);
        assertThat(BrowserGuideJudge.judge(events, List.of(new GuideRead(null, T0.plusSeconds(20))), false)).isEqualTo(SKIPPED);
    }
}
