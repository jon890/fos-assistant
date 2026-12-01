package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 모델이 낸 단계를 방금 읽은 화면과 맞춰 보고 사람 몫은 거절하거나 멈출 곳으로 두는지 본다. */
class McpBrowserActPlanTest {

    private static final PageRead READ = new PageRead(PageReadStatus.OK, "booking.example.com", "신청서", "본문", false, List.of(
        Map.of("ref", "e1", "kind", "input", "label", "이름", "input_type", "text"),
        Map.of("ref", "e2", "kind", "input", "label", "비밀번호", "input_type", "password", "human_only", true, "reason", "secret"),
        Map.of("ref", "e3", "kind", "button", "label", "다음"),
        Map.of("ref", "e4", "kind", "button", "label", "신청하기", "human_only", true, "reason", "publish"),
        Map.of("ref", "e5", "kind", "input", "label", "동의", "input_type", "checkbox"),
        Map.of("ref", "e6", "kind", "input", "label", "주소", "input_type", "text", "readonly", true),
        Map.of("ref", "e7", "kind", "select", "label", "연도", "options", List.of("2025", "2026", "2026년")),
        Map.of("ref", "e8", "kind", "select", "label", "꺼진 연도", "options", List.of("2025"), "disabled", true),
        Map.of("ref", "e9", "kind", "editor", "label", "소개"),
        Map.of("ref", "e10", "kind", "input", "label", "알림", "input_type", "checkbox", "toggle", true, "checked", true),
        Map.of("ref", "e11", "kind", "input", "label", "공개", "input_type", "radio", "toggle", true, "checked", false)), false, "S1");


    @Test
    @DisplayName("비밀번호 칸 넣기, 마지막이 아닌 사람 몫 단추, 없는 요소, 글을 못 넣는 칸과 읽기 전용 칸은 거절한다")
    void refusesHumanOnlyAndInvalid() {
        assertThat(status(List.of(PageStep.type("e2", "1234")))).isEqualTo("human_only");
        assertThat(status(List.of(PageStep.click("e4"), PageStep.click("e3")))).isEqualTo("human_only_not_last");
        assertThat(status(List.of(PageStep.click("e99")))).isEqualTo("unknown_element");
        assertThat(status(List.of(PageStep.type("e5", "예")))).isEqualTo("invalid_step");
        assertThat(status(List.of(PageStep.type("e6", "서울")))).isEqualTo("invalid_step");
        assertThat(McpBrowserActPlan.refusal(READ, List.of(PageStep.type("e1", "홍길동"), PageStep.click("e5"), PageStep.click("e4"))))
            .isEmpty();
    }


    @Test
    @DisplayName("마지막 사람 몫 단추는 단계에서 빼 멈출 곳으로 두고 승인 지문과 요소 이름을 담는다")
    void movesLastHumanOnlyToStop() {
        BrowserActRequest request = McpBrowserActPlan.request(READ, "T1", List.of(PageStep.type("e1", "홍길동"), PageStep.click("e4")));

        assertThat(request.steps()).singleElement().extracting(BrowserActRequest.Step::label).isEqualTo("이름");
        assertThat(request.stopLabel()).isEqualTo("신청하기");
        // 승인 지문은 남은 단계의 대상 요소로 만들고 멈출 단추는 넣지 않는다
        assertThat(request.screen()).isEqualTo(READ.screen(List.of("e1"))).isNotEqualTo(READ.screen(List.of("e1", "e4")));
    }


    @Test
    @DisplayName("고르기는 꺼지지 않은 고르기 칸에서 이름이 정확히 하나인 선택지만 받고, 아니면 선택지를 함께 돌려주며, 한 줄 칸에는 줄바꿈 글을 넣지 않는다")
    void validatesSelectAndLineBreaks() {
        assertThat(McpBrowserActPlan.refusal(READ, List.of(PageStep.select("e7", "2026")))).isEmpty();
        assertThat(McpBrowserActPlan.refusal(READ, List.of(PageStep.select("e7", "2030"))).orElseThrow())
            .containsEntry("status", "invalid_step").containsEntry("options", List.of("2025", "2026", "2026년"));
        assertThat(status(List.of(PageStep.select("e8", "2025")))).isEqualTo("invalid_step");
        assertThat(status(List.of(PageStep.select("e1", "2025")))).isEqualTo("invalid_step");
        assertThat(status(List.of(PageStep.type("e1", "첫 줄\n둘째 줄")))).isEqualTo("invalid_step");
        assertThat(McpBrowserActPlan.refusal(READ, List.of(PageStep.type("e9", "첫 문단\n\n둘째 문단")))).isEmpty();
    }


    @Test
    @DisplayName("켜고 끄는 대상의 단계는 지금 켜짐 상태와 라디오 단추인지를 카드에 넘긴다")
    void carriesToggleStateToCard() {
        BrowserActRequest request = McpBrowserActPlan.request(READ, "T1", List.of(PageStep.click("e10"), PageStep.click("e11"), PageStep.click("e3")));

        assertThat(request.steps()).extracting(BrowserActRequest.Step::checked).containsExactly(true, false, null);
        assertThat(request.steps()).extracting(BrowserActRequest.Step::radio).containsExactly(false, true, false);
    }


    private static String status(List<PageStep> steps) {
        return String.valueOf(McpBrowserActPlan.refusal(READ, steps).orElseThrow().get("status"));
    }
}
