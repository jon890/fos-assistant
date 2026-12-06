package com.bifos.assistant.memory.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.application.dto.ConversationRef;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 출처 표시마다 대화 링크를 다는 규칙을 고정한다. 대화를 열 수 있는지는 port 가 정한다. */
class MemoryProvenanceLinksTest {

    private static final CurrentUser USER = new CurrentUser(7L, "user@example.com", "user", 1L, UserRole.MEMBER);
    private static final Instant AT = Instant.parse("2026-12-05T01:02:03Z");
    private static final UUID ROOM_ID = UUID.fromString("00000000-0000-0000-0000-000000000011");


    @Test
    @DisplayName("대화방은 공개 식별자로, 지난 대화는 실행 번호로, 열 수 없는 대화와 대화 밖 실행은 링크 없이 낸다")
    void linksByWhatTheRequesterCanOpen() {
        List<Collection<Long>> asked = new ArrayList<>();
        MemoryProvenanceLinks links = new MemoryProvenanceLinks((userId, ids) -> {
            assertThat(userId).isEqualTo(USER.id());
            asked.add(ids);
            return Map.of(1L, new ConversationRef(ROOM_ID), 2L, new ConversationRef(null));
        });
        Memory marked = memory(10L, MemoryProvenance.NONE.with(List.of(
            new Mark(Kind.EXTERNAL, 1L, 101L, AT),
            new Mark(Kind.UNATTENDED, 2L, 102L, AT.plusSeconds(1)),
            new Mark(Kind.EXTERNAL, 3L, 103L, AT.plusSeconds(2)),
            new Mark(Kind.UNATTENDED, null, 104L, AT.plusSeconds(3)))));
        Memory plain = memory(11L, MemoryProvenance.NONE);

        Map<Long, List<ProvenanceLink>> result = links.of(USER, List.of(marked, plain));

        assertThat(asked).containsExactly(List.of(1L, 2L, 3L));
        assertThat(result).containsOnlyKeys(10L);
        assertThat(result.get(10L)).containsExactly(
            new ProvenanceLink(Kind.EXTERNAL, AT, ROOM_ID, null),
            new ProvenanceLink(Kind.UNATTENDED, AT.plusSeconds(1), null, 102L),
            new ProvenanceLink(Kind.EXTERNAL, AT.plusSeconds(2), null, null),
            new ProvenanceLink(Kind.UNATTENDED, AT.plusSeconds(3), null, null));
    }


    @Test
    @DisplayName("표시가 없으면 port 를 부르지 않는다")
    void skipsPortWithoutMarks() {
        MemoryProvenanceLinks links = new MemoryProvenanceLinks((userId, ids) -> {
            throw new AssertionError("port 를 부르면 안 된다");
        });

        assertThat(links.of(USER, List.of(memory(12L, MemoryProvenance.NONE)))).isEmpty();
    }


    private static Memory memory(Long id, MemoryProvenance provenance) {
        Memory memory = Memory.document(USER.id(), "knowledge", "doc-" + id, "제목", "본문", AT);
        ReflectionTestUtils.setField(memory, "id", id);
        return memory.provenance(provenance);
    }
}
