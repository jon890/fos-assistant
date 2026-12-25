package com.bifos.assistant;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@BackendIntegrationTest
class SiteTaskKnowledgeDropTest {

    @Test
    @DisplayName("옛 개인 사이트 요령과 그 이력, 저장 기록만 지우고 주제 요령, 공용 파일, 제안, 다른 영역의 기억은 남긴다")
    void dropsOnlySiteRows(@Autowired JdbcTemplate jdbc) {
        SiteTaskKnowledgeDropCheck.verify(jdbc);
    }
}
