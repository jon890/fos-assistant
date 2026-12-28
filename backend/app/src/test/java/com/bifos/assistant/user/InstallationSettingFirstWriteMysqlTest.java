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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 줄이 없는 설정의 첫 저장 둘이 겹쳐도 서로 다른 줄이면 막지 않는지 본다. 빈 자리 잠금은 MySQL 에만 있어 H2 에서는 드러나지 않는다.
 *
 * <p>두 요청이 잠금과 저장 사이에서 만나는 때를 고정하지 못하므로 매번 줄을 비우고 되풀이한다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class InstallationSettingFirstWriteMysqlTest {

    private static final int ROUNDS = 40;
    private static final CurrentUser FIRST = admin(1L);
    private static final CurrentUser SECOND = admin(2L);

    @Autowired
    ToolsetVisibilityService toolsets;

    @Autowired
    MemoryContextSettings memory;

    @Autowired
    JdbcTemplate jdbc;


    @Test
    @DisplayName("서로 다른 설정의 첫 저장이 겹쳐도 둘 다 저장된다")
    void savesFirstSettingsOfTwoKinds() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            clear();

            assertThat(TogetherCalls.outcomes(() -> hide(FIRST), () -> memory.save(SECOND, 4_000, 10_000))).as("%d 번째", round)
                .containsOnly(TogetherCalls.DONE);
            assertThat(rows()).isEqualTo(2);
        }
    }


    @Test
    @DisplayName("두 관리자가 같은 설정을 처음 저장하는 일이 겹치면 줄은 하나이고, 진 쪽은 서버 오류가 아니라 AGENT_BUSY 를 받는다")
    void keepsOneRowForSameSetting() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            clear();

            assertThat(TogetherCalls.outcomes(() -> hide(FIRST), () -> hide(SECOND))).as("%d 번째", round)
                .contains(TogetherCalls.DONE)
                .isSubsetOf(TogetherCalls.DONE, ErrorCode.AGENT_BUSY.name());
            assertThat(rows()).isEqualTo(1);
        }
    }


    private void hide(CurrentUser admin) {
        toolsets.save(admin, List.of("web"));
    }


    private void clear() {
        jdbc.update("DELETE FROM installation_setting");
    }


    private Integer rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM installation_setting", Integer.class);
    }


    private static CurrentUser admin(long id) {
        return new CurrentUser(id, "admin-" + id + "@example.com", "관리자", id, UserRole.ADMIN);
    }
}
