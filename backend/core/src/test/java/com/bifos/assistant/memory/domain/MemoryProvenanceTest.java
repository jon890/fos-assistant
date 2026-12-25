package com.bifos.assistant.memory.domain;

import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 출처 표시를 더하는 규칙과 JSON 왕복을 확인한다(docs/features/memory/memory/flow.md 의 「출처 표시」). */
class MemoryProvenanceTest {

    private static final Instant T0 = Instant.parse("2026-12-04T00:00:00Z");
    private final MemoryProvenanceConverter converter = new MemoryProvenanceConverter();


    @Test
    @DisplayName("종류와 대화가 같은 표시는 늦은 것 하나만 남고 다른 종류는 따로 남는다")
    void keepsLatestPerKindAndConversation() {
        Mark first = new Mark(Kind.EXTERNAL, 7L, 1L, T0);
        Mark later = new Mark(Kind.EXTERNAL, 7L, 2L, T0.plusSeconds(60));
        Mark unattended = new Mark(Kind.UNATTENDED, 7L, 2L, T0.plusSeconds(60));

        MemoryProvenance merged = MemoryProvenance.NONE.with(List.of(first)).with(List.of(later, unattended));

        assertThat(merged.marks()).containsExactly(later, unattended);
    }


    @Test
    @DisplayName("종류마다 최근 대화 다섯 개까지 남긴다")
    void keepsFiveLatestConversationsPerKind() {
        List<Mark> marks = new ArrayList<>();
        for (long conversation = 1; conversation <= 7; conversation++) {
            marks.add(new Mark(Kind.EXTERNAL, conversation, conversation, T0.plusSeconds(conversation)));
        }
        marks.add(new Mark(Kind.UNATTENDED, 1L, 1L, T0));

        MemoryProvenance merged = MemoryProvenance.NONE.with(marks);

        assertThat(merged.marks()).filteredOn(mark -> mark.kind() == Kind.EXTERNAL)
            .extracting(Mark::conversationId)
            .containsExactly(3L, 4L, 5L, 6L, 7L);
        assertThat(merged.marks()).filteredOn(mark -> mark.kind() == Kind.UNATTENDED).hasSize(1);
    }


    @Test
    @DisplayName("JSON 으로 왕복하고, 빈 표시는 NULL 이며 모양이 어긋나면 실패한다")
    void roundTripsJson() {
        MemoryProvenance provenance = new MemoryProvenance(List.of(
            new Mark(Kind.EXTERNAL, 12L, 345L, T0), new Mark(Kind.UNATTENDED, null, 346L, T0.plusSeconds(1))));

        String column = converter.convertToDatabaseColumn(provenance);

        assertThat(column).contains("\"version\":1").contains("\"kind\":\"EXTERNAL\"");
        assertThat(converter.convertToEntityAttribute(column)).isEqualTo(provenance);
        assertThat(converter.convertToDatabaseColumn(MemoryProvenance.NONE)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isEqualTo(MemoryProvenance.NONE);
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{\"version\":2,\"marks\":[]}"))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("출처 표시의 저장 글은 대화가 없는 표시에도 conversationId 칸을 null 로 둔다")
    void keepsStoredMarks() {
        String column = converter.convertToDatabaseColumn(new MemoryProvenance(List.of(new Mark(Kind.UNATTENDED, null, 346L, T0))));

        assertThat(column).contains("\"marks\":[{\"kind\":\"UNATTENDED\",\"conversationId\":null,\"executionId\":346,\"at\":\"" + T0 + "\"}]");
        assertThat(JsonMapper.builder().build().readTree(column).propertyNames()).containsExactlyInAnyOrder("version", "marks");
    }
}
