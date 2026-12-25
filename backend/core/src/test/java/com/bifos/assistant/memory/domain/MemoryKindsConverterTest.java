package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemoryKindsConverterTest {
    private final MemoryKindsConverter converter = new MemoryKindsConverter();


    @Test
    @DisplayName("준 순서와 상관없이 정해진 순서로 겹치지 않게 적고, 종류가 없으면 NULL 로 적는다")
    void writesInFixedOrder() {
        var kinds = new MemoryKinds(List.of(MemoryKind.INTERVIEW, MemoryKind.CAREER, MemoryKind.INTERVIEW));

        assertThat(converter.convertToDatabaseColumn(kinds)).isEqualTo("[\"career\",\"interview\"]");
        assertThat(converter.convertToDatabaseColumn(MemoryKinds.NONE)).isNull();
        assertThat(kinds.toString()).as("로그에 key 를 남기지 않는다").isEqualTo("MemoryKinds[count=2]");
    }


    @Test
    @DisplayName("읽을 때 모르는 key 는 그 key 만 버리고, 배열이 아니면 실패한다")
    void dropsUnknownKeysOnRead() {
        assertThat(converter.convertToEntityAttribute("[\"hobby\",\"study\",3]").keys()).containsExactly("study");
        assertThat(converter.convertToEntityAttribute(null)).isEqualTo(MemoryKinds.NONE);
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{\"a\":1}")).isInstanceOf(IllegalStateException.class);
    }
}
