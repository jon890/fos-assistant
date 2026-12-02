package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Line;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BriefingLinesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("줄의 줄바꿈과 공백을 정리하고 참고 표지만 옮긴다")
    void normalizesLines() {
        assertThat(BriefingLines.read(JSON.readTree("""
            {"lines":["  ","  새 소식\\n둘째 문장  ",{"text":" 어제 소식 ","reference":true},{"text":"새 항목"}]}
            """))).containsExactly(new Line("새 소식 둘째 문장", false), new Line("어제 소식", true), new Line("새 항목", false));
    }


    @Test
    @DisplayName("잘못된 항목 하나가 있으면 플러그인 결과 전체를 거절한다")
    void rejectsMalformedResult() {
        for (String data : new String[] {"{}", "{\"lines\":null}", "{\"lines\":[\"소식\",5]}",
            "{\"lines\":[{\"text\":\"소식\",\"reference\":\"true\"}]}",
            "{\"lines\":[{\"text\":\"소식\",\"extra\":true}]}"}) {
            assertThatThrownBy(() -> BriefingLines.read(JSON.readTree(data))).isInstanceOf(BriefingLines.Invalid.class);
        }
    }


    @Test
    @DisplayName("남은 줄을 합쳐 2,000자까지 받는다")
    void limitsTotalCharacters() {
        String thousand = "가".repeat(1_000);
        var result = JSON.createObjectNode();
        var lines = result.putArray("lines").add(thousand).add(" " + thousand + " ");
        assertThat(BriefingLines.read(result)).hasSize(2);
        lines.add("나");
        assertThatThrownBy(() -> BriefingLines.read(result)).hasMessage("too_long");
    }
}
