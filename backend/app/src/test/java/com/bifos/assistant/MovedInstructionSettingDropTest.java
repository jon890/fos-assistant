package com.bifos.assistant;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@BackendIntegrationTest
class MovedInstructionSettingDropTest {

    @Test
    @DisplayName("DB 로 옮긴 절의 그룹 설정 줄만 지우고 다른 절과 다른 설정은 남긴다")
    void dropsOnlyMovedSection(@Autowired JdbcTemplate jdbc) {
        MovedInstructionSettingDropCheck.verify(jdbc);
    }
}
