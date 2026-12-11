package com.bifos.assistant.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestContextManager;

/** 실제 기동 검사가 기존 통합 검사 컨텍스트와 스키마를 닫지 않는지 확인한다. */
class ContentDraftSnapshotContextIsolationTest {
    @BackendIntegrationTest
    static class SharedContext {
    }

    static class ClaimContext extends ConnectorExecutionClaimTestSupport {
    }


    @Test
    @DisplayName("Flyway 기동과 종료 뒤에도 공유 검사와 claim 검사의 스키마가 살아 있다")
    void preservesCachedSchemasAcrossMigratedStartup() throws Exception {
        var shared = new TestContextManager(SharedContext.class).getTestContext().getApplicationContext();
        var claim = new TestContextManager(ClaimContext.class).getTestContext().getApplicationContext();
        var sharedJdbc = shared.getBean(JdbcTemplate.class);
        var claimJdbc = claim.getBean(JdbcTemplate.class);
        // 검사 설정이 컨텍스트마다 DB 를 따로 주므로 두 컨텍스트의 줄 수를 각자 센다
        long claimBefore = claimJdbc.queryForObject("select count(*) from app_user", Long.class);
        long sharedBefore = sharedJdbc.queryForObject("select count(*) from app_user", Long.class);

        var migration = new ContentDraftSnapshotJpaMigrationTest();
        new TestContextManager(ContentDraftSnapshotJpaMigrationTest.class).prepareTestInstance(migration);
        migration.validatesSnapshotAndJobAgainstMigratedSchema();

        assertThat(claimJdbc.queryForObject("select count(*) from app_user", Long.class)).isEqualTo(claimBefore);
        assertThat(sharedJdbc.queryForObject("select count(*) from app_user", Long.class)).isEqualTo(sharedBefore);
    }
}
