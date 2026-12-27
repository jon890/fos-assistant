package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 기억의 가림 칸이 데이터 key 의 암호문으로 남고 그 기억의 줄에서만 풀리는지 본다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」). */
@BackendIntegrationTest
@Transactional
class MemoryProfileHoldTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "admin", 1L, UserRole.ADMIN);
    private static final String QUOTE = "호칭-표식-5512 라고 불러 줘.";
    private static final String REST = " 매운 건 못 먹어";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    MemoryRepository repository;

    @Autowired
    JdbcTemplate jdbc;


    private static MemoryProfileHold mixed(int revision) {
        return MemoryProfileHold.split(revision, List.of(new Segment("name", QUOTE), new Segment(null, REST)), "음식", "매운 것을 못 먹는다");
    }


    @Test
    @DisplayName("가림을 쓰면 DB 에는 암호문만 남고 다시 읽으면 같은 조각이다")
    void storesSealedHold() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "호칭과 음식", QUOTE + REST, false);

        holds.write(memory, mixed(memory.revision()));

        String stored = jdbc.queryForObject("SELECT profile_hold FROM memory WHERE id = ?", String.class, memory.id());
        assertThat(stored).startsWith("v1.").doesNotContain("호칭-표식-5512");
        assertThat(holds.holdOf(memory)).contains(mixed(memory.revision()));
        assertThat(holds.heldIdsOf(ADMIN.id())).contains(memory.id());
    }


    @Test
    @DisplayName("다른 기억의 줄로 옮긴 가림 암호문은 풀리지 않아 읽지 못한 가림이 된다")
    void movedHoldDoesNotOpen() {
        Memory first = memories.create(ADMIN, MemoryScope.USER, "첫 기억", QUOTE + REST, false);
        Memory second = memories.create(ADMIN, MemoryScope.USER, "둘째 기억", "다른 본문", false);
        holds.write(first, mixed(first.revision()));
        String stored = jdbc.queryForObject("SELECT profile_hold FROM memory WHERE id = ?", String.class, first.id());

        jdbc.update("UPDATE memory SET profile_hold = ? WHERE id = ?", stored, second.id());

        Memory reloaded = repository.findById(second.id()).orElseThrow();
        assertThat(holds.holdsOf(List.of(reloaded)).get(second.id())).isSameAs(MemoryProfileHolds.UNREADABLE);
    }


    @Test
    @DisplayName("가림을 지우면 그 기억은 가림이 없는 줄로 읽힌다")
    void clearsHold() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "호칭", QUOTE, false);
        holds.write(memory, MemoryProfileHold.unsplitAt(memory.revision()));

        holds.clear(memory);

        assertThat(holds.holdOf(memory)).isEmpty();
        assertThat(holds.holdsOf(List.of(memory))).isEmpty();
    }
}
