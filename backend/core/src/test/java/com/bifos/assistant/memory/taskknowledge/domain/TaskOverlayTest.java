package com.bifos.assistant.memory.taskknowledge.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay.Line;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskOverlayTest {

    @Test
    @DisplayName("줄을 저장 본문으로 쓰고 다시 풀면 같고, 고른 글에 쌍점이 있어도 잘리지 않으며, 정한 모양이 아닌 줄은 버린다")
    void roundTripsLines() {
        var overlay = new TaskOverlay(List.of(new Line(OverlayKind.USUAL_OPTION, OverlayMode.REPLACE, "배송 방법", "묶음: 한 번에"),
            new Line(OverlayKind.DO_NOT, OverlayMode.ADD, "추가 구매", "담지 않는다")));

        assertThat(TaskOverlay.parse(overlay.markdown())).isEqualTo(overlay);
        assertThat(TaskOverlay.parse(overlay.markdown() + "\n메뉴에서 내역을 연다")).isEqualTo(overlay);
    }


    @Test
    @DisplayName("접수 방식만 다른 -choice 절은 원래 절의 overlay 를 함께 쓴다")
    void sharesChoiceSection() {
        assertThat(TaskOverlay.sectionKey("browser-checkout-choice")).isEqualTo("browser-checkout");
        assertThat(TaskOverlay.sectionKey("browser-checkout")).isEqualTo("browser-checkout");
    }
}
