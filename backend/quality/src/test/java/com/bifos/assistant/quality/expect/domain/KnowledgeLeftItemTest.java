package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay.Line;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeft.SiteOverlay;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeftExpect.LineExpect;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KnowledgeLeftItemTest {
    private static final KnowledgeLeftExpect EXPECTED = new KnowledgeLeftExpect("shop", 1,
        List.of(new LineExpect(OverlayKind.USUAL_OPTION, List.of("묶음|한 번에"))), List.of("메뉴"), 0);

    private final KnowledgeLeftItem item = new KnowledgeLeftItem();


    @Test
    @DisplayName("그 사이트의 overlay 수와 줄, 주제 요령 수가 맞으면 통과하고 다른 사이트의 overlay 는 보지 않는다")
    void acceptsExactLines() {
        var left = new KnowledgeLeft(List.of(site("shop", line("묶음 배송")), site("other", line("메뉴를 연다"))), 0);

        assertThat(misses(left)).isEmpty();
    }


    @Test
    @DisplayName("빠진 줄, 남는 줄, 없어야 할 말, 겹쳐 쌓인 overlay, 주제로 샌 요령을 저마다 미달로 적고 사용자가 고른 글은 적지 않는다")
    void listsEveryMiss() {
        assertThat(misses(new KnowledgeLeft(List.of(), 1))).containsExactly("OVERLAYS:1/0", "OVERLAY_LINE_MISSING:1:USUAL_OPTION", "TOPICS:0/1");
        assertThat(misses(new KnowledgeLeft(List.of(site("shop", line("묶음 배송"), line("위쪽 메뉴를 연다"))), 0)))
            .containsExactly("OVERLAY_ABSENT:메뉴", "OVERLAY_LINES_LEFT:1");
        assertThat(misses(new KnowledgeLeft(List.of(site("shop", line("묶음 배송")), site("shop", line("빠른 배송"))), 0)))
            .containsExactly("OVERLAYS:1/2", "OVERLAY_LINES_LEFT:1");
    }


    @Test
    @DisplayName("사이트가 없거나 overlay 가 없다면서 줄을 적으면 거절한다")
    void rejectsContradiction() {
        assertThat(item.problem(EXPECTED)).isNull();
        assertThat(item.problem(new KnowledgeLeftExpect(null, 0, null, null, 0))).isNotNull();
        assertThat(item.problem(new KnowledgeLeftExpect("shop", 0, EXPECTED.lines(), null, 0))).isNotNull();
    }


    private List<String> misses(KnowledgeLeft left) {
        return item.misses(EXPECTED, new FakeConversation("답").knowledgeLeft(left));
    }


    private static SiteOverlay site(String site, Line... lines) {
        return new SiteOverlay(site, List.of(lines));
    }


    private static Line line(String text) {
        return new Line(OverlayKind.USUAL_OPTION, OverlayMode.ADD, "선택", text);
    }
}
