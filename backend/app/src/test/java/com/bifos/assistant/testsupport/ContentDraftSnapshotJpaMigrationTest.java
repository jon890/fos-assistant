package com.bifos.assistant.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.AssistantApplication;
import java.sql.Types;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;

/** 엔티티 생성 스키마 대신 실제 Flyway 스키마로 H2의 JPA 기동을 확인한다. */
@BackendIntegrationTest
class ContentDraftSnapshotJpaMigrationTest {
    @Test
    @DisplayName("H2의 실제 Flyway 스키마로 snapshot과 job 엔티티를 검증한다")
    void validatesSnapshotAndJobAgainstMigratedSchema() {
        // 공유 검사 캐시에 컨텍스트를 더 넣으면 캐시가 다른 검사의 컨텍스트를 닫아 다시 띄우게 만든다.
        // 실제 애플리케이션은 별도 DB로 띄우고 이 검사 안에서 닫아 캐시의 수명과 분리한다.
        var url = "jdbc:h2:mem:content-preview-migration-" + UUID.randomUUID() + ";MODE=MySQL";
        try (var context = new SpringApplicationBuilder(AssistantApplication.class, IntegrationTestDoubles.class)
            .profiles("test")
            .run("--server.port=0", "--spring.datasource.url=" + url,
                "--spring.flyway.enabled=true", "--spring.jpa.hibernate.ddl-auto=validate",
                "--spring.jpa.properties.hibernate.dialect=" + JsonInTextDialect.class.getName())) {
            var flyway = context.getBean(Flyway.class);
            var jdbc = context.getBean(JdbcTemplate.class);
            assertThat(flyway.info().pending()).isEmpty();
            assertThat(flyway.info().applied()).isNotEmpty();
            assertThat(jdbc.queryForObject("select count(*) from content_draft_snapshot", Long.class)).isZero();
        }
    }


    /**
     * H2 는 {@code TEXT}, {@code VARCHAR}, {@code LONGTEXT} 칸을 자기 타입 이름으로 답해 JSON 매핑의 {@code columnDefinition} 과 이름이 다르다. 글자 칸에 둔
     * JSON 매핑을 같은 타입으로 본다. 실제 칸 타입은 {@code MysqlMigrationTest} 가 MySQL 에서 검증한다.
     */
    public static final class JsonInTextDialect extends H2Dialect {

        private static final Set<Integer> TEXT = Set.of(Types.VARCHAR, Types.CLOB);


        public JsonInTextDialect(DialectResolutionInfo info) {
            super(info);
        }


        @Override
        public boolean equivalentTypes(int mapped, int stored) {
            return mapped == SqlTypes.JSON && TEXT.contains(stored) || super.equivalentTypes(mapped, stored);
        }
    }
}
