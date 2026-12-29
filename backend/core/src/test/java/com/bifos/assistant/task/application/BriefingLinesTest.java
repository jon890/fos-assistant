package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Line;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BriefingLinesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("줄의 줄바꿈과 공백을 정리하고 참고 표지만 옮긴다")
    void normalizesLines() {
        assertThat(BriefingTargets.readLines(resultOf("""
            {"lines":["  ","  새 소식\\n둘째 문장  ",{"text":" 어제 소식 ","reference":true},{"text":"새 항목"}]}
            """))).containsExactly(new Line("새 소식 둘째 문장", false), new Line("어제 소식", true), new Line("새 항목", false));
    }


    @Test
    @DisplayName("잘못된 항목 하나가 있으면 플러그인 결과 전체를 거절한다")
    void rejectsMalformedResult() {
        for (String data : new String[] {"{}", "{\"lines\":null}", "{\"lines\":[\"소식\",5]}",
            "{\"lines\":[{\"text\":\"소식\",\"reference\":\"true\"}]}",
            "{\"lines\":[{\"text\":\"소식\",\"extra\":true}]}"}) {
            assertThatThrownBy(() -> BriefingTargets.readLines(resultOf(data))).isInstanceOf(RuntimeException.class);
        }
    }


    @Test
    @DisplayName("참고 표지가 null이면 줄 오류로 거절하고 줄 목록이 없으면 목록 오류로 거절한다")
    void reportsInvalidShape() {
        assertThatThrownBy(() -> BriefingTargets.readLines(resultOf("""
            {"lines":[{"text":"소식","reference":null}]}
            """))).hasMessage("invalid_line");
        assertThatThrownBy(() -> BriefingTargets.readLines(CallResult.success(null))).hasMessage("invalid_lines");
    }


    @Test
    @DisplayName("남은 줄을 합쳐 2,000자까지 받는다")
    void limitsTotalCharacters() {
        String thousand = "😀".repeat(1_000);
        var result = JSON.createObjectNode();
        var lines = result.putArray("lines").add(thousand).add(" " + thousand + " ");
        assertThat(BriefingTargets.readLines(CallResult.success(result))).hasSize(2);
        lines.add("나");
        assertThatThrownBy(() -> BriefingTargets.readLines(CallResult.success(result))).hasMessage("too_long");
    }


    private static CallResult resultOf(String data) {
        return CallResult.success(JSON.readTree(data));
    }
}
