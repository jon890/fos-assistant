package com.bifos.assistant.connector.connection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkippedSkillsConverterTest {

    private final SkippedSkillsConverter converter = new SkippedSkillsConverter();


    @Test
    @DisplayName("저장된 글은 모르는 칸이 있거나 깨졌어도 읽어 다시 쓰면 그대로다")
    void keepsStoredText() {
        for (String stored : List.of("[{\"name\":\"demo-runner\",\"reasons\":[\"terminal_off\"]}]",
            "[ {\"name\":\"demo-runner\",\"later\":1} ]", "{", "")) {
            assertThat(converter.convertToDatabaseColumn(converter.convertToEntityAttribute(stored))).isEqualTo(stored);
        }
    }


    @Test
    @DisplayName("모르는 칸은 넘기고 NULL 과 깨진 글은 빈 목록이다")
    void readsSkills() {
        assertThat(converter.convertToEntityAttribute("[{\"name\":\"demo-runner\",\"later\":1}]").skills())
            .containsExactly(new SkippedSkill("demo-runner", List.of()));
        assertThat(converter.convertToEntityAttribute(null).skills()).isEmpty();
        assertThat(converter.convertToEntityAttribute("{").skills()).isEmpty();
    }


    @Test
    @DisplayName("같은 목록을 다시 기록하면 저장된 값과 같고 빈 기록은 NULL 이다")
    void equalsStoredValue() {
        SkippedSkills recorded = SkippedSkills.of(List.of(new SkippedSkill("demo-runner", List.of("terminal_off"))));

        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(recorded))).isEqualTo(recorded);
        assertThat(converter.convertToDatabaseColumn(SkippedSkills.of(List.of()))).isNull();
        assertThat(SkippedSkills.of(null)).isEqualTo(converter.convertToEntityAttribute(null));
    }
}
