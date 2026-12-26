package com.bifos.assistant;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@BackendIntegrationTest
class IdentityPerPersonMigrationTest {

    @Test
    @DisplayName("사이트마다 저장한 본인 정보만 지우고 로그인 줄과 쿠키 삭제를 기다리는 줄은 남기며, 한 사이트라도 껐던 사용자는 꺼진 채로 둔다")
    void dropsOnlySiteIdentities(@Autowired JdbcTemplate jdbc) {
        IdentityPerPersonCheck.verify(jdbc);
    }
}
