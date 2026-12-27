package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunRows;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;

/** 앞 검사가 평가 DB 에 남긴 줄을 다음 검사가 보지 않는지 본다. 그래서 순서를 정해 둔다. */
@BackendIntegrationTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EvalDatabaseCleanupTest {

    private static boolean left;

    @Autowired
    EvalRunStore runs;


    @Test
    @Order(1)
    @DisplayName("평가 한 줄을 남긴다")
    void leavesRun() {
        runs.save(QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("service-concepts")), Instant.now()));
        assertThat(EvalRunRows.all(runs)).hasSize(1);
        left = true;
    }


    @Test
    @Order(2)
    @DisplayName("앞 검사가 평가 DB 에 남긴 줄이 없다")
    void seesNoLeftRun() {
        assumeTrue(left, "앞 순서의 검사와 함께 돌아야 한다");
        assertThat(EvalRunRows.all(runs)).isEmpty();
    }
}
