package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.application.ToolsetVisibilityService;
import com.bifos.assistant.memory.application.MemoryContextSettings;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.TogetherCalls;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 줄이 없는 그룹 설정의 첫 저장 둘이 겹쳐도 서로 다른 줄이면 막지 않는지 본다. 빈 자리 잠금은 MySQL 에만 있어 H2 에서는 드러나지 않는다.
 *
 * <p>두 요청이 잠금과 저장 사이에서 만나는 때를 고정하지 못하므로 매번 새 그룹으로 되풀이한다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class GroupSettingFirstWriteMysqlTest {

    private static final int ROUNDS = 40;
    /** 다른 테스트가 쓰지 않는 그룹 번호에서 시작한다. */
    private static final long FIRST_GROUP = 8_301_000_000L;
    private static final AtomicLong NEXT_GROUP = new AtomicLong(FIRST_GROUP);

    @Autowired
    ToolsetVisibilityService toolsets;

    @Autowired
    MemoryContextSettings memory;

    @Autowired
    JdbcTemplate jdbc;


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM group_setting WHERE group_id BETWEEN ? AND ?", FIRST_GROUP, NEXT_GROUP.get());
    }


    @Test
    @DisplayName("두 그룹의 관리자가 동시에 첫 설정을 저장해도 둘 다 저장된다")
    void savesFirstSettingsOfTwoGroups() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            CurrentUser first = admin();
            CurrentUser second = admin();

            assertThat(TogetherCalls.outcomes(() -> hide(first), () -> hide(second))).as("%d 번째", round).containsOnly(TogetherCalls.DONE);
        }
    }


    @Test
    @DisplayName("한 그룹에서 서로 다른 설정의 첫 저장이 겹쳐도 둘 다 저장된다")
    void savesFirstSettingsOfTwoKinds() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            CurrentUser admin = admin();

            assertThat(TogetherCalls.outcomes(() -> hide(admin), () -> memory.save(admin, 4_000, 10_000))).as("%d 번째", round)
                .containsOnly(TogetherCalls.DONE);
        }
    }


    @Test
    @DisplayName("같은 설정의 첫 저장 둘이 겹치면 줄은 하나이고, 진 쪽은 서버 오류가 아니라 AGENT_BUSY 를 받는다")
    void keepsOneRowForSameSetting() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            CurrentUser admin = admin();

            assertThat(TogetherCalls.outcomes(() -> hide(admin), () -> hide(admin))).as("%d 번째", round)
                .contains(TogetherCalls.DONE)
                .isSubsetOf(TogetherCalls.DONE, ErrorCode.AGENT_BUSY.name());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM group_setting WHERE group_id = ?", Integer.class, admin.groupId())).isEqualTo(1);
        }
    }


    private void hide(CurrentUser admin) {
        toolsets.save(admin, List.of("web"));
    }


    private static CurrentUser admin() {
        long group = NEXT_GROUP.incrementAndGet();
        return new CurrentUser(group, "admin-" + group + "@example.com", "관리자", group, UserRole.ADMIN);
    }
}
