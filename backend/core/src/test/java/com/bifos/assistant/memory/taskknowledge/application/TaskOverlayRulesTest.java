package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.config.TaskOverlayProperties;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay.Line;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TaskOverlayRulesTest {
    private final TaskOverlayRules rules = new TaskOverlayRules(new TaskOverlayProperties(2, 10, 20));


    @ParameterizedTest
    @CsvSource({"배송 방법,가나다라마바사아자차카타파하가나다라마바사,text", "가나다라마바사아자차카,고른다,about", "배송: 방법,고른다,쌍점",
        "여는 곳,https://example.org,웹 주소", "여는 곳,example.org 에서,웹 주소", "# 제목,고른다,제목 기호", "순서,먼저 목록을 연다.,공용 절"})
    @DisplayName("크기, 쌍점, 주소, 제목 기호, 공용에 있는 줄은 몇 번째 줄인지와 까닭을 돌려준다")
    void explainsRefusedLine(String about, String text, String reason) {
        assertThat(rules.problem(overlay(about, text), "- 먼저  목록을 연다.\n다음 줄")).hasValueSatisfying(problem -> assertThat(problem)
            .startsWith("1번째 줄").contains(reason));
    }


    @ParameterizedTest
    @ValueSource(strings = {"묶음 배송을 고른다", "0.5 배속을 고른다", "용량은 1.5L 로"})
    @DisplayName("소수가 든 고른 값은 웹 주소로 보지 않는다")
    void acceptsChoices(String text) {
        assertThat(rules.problem(overlay("배송 방법", text), "")).isEmpty();
    }


    @Test
    @DisplayName("줄 수가 상한을 넘으면 보낸 수를 알려 준다")
    void limitsLines() {
        Line line = overlay("선택", "값").lines().getFirst();
        assertThat(rules.problem(new TaskOverlay(List.of(line, line, line)), "")).hasValueSatisfying(problem -> assertThat(problem).contains("2줄까지", "3개"));
    }


    private static TaskOverlay overlay(String about, String text) {
        return new TaskOverlay(List.of(new Line(OverlayKind.USUAL_OPTION, OverlayMode.ADD, about, text)));
    }
}
