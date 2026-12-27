package com.bifos.assistant.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 앞 검사가 남긴 것을 다음 검사가 본다. 그래서 순서를 정해 두고, 남기는 검사와 보는 검사를 짝으로 둔다. */
@BackendIntegrationTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DatabaseCleanupListenerTest {

    /** 앞 검사가 남긴 사용자의 메일이다. */
    private static final List<String> LEFT = new ArrayList<>();
    /** 앞 검사가 고치고 지우기 전의 지시문 줄이다. */
    private static List<Map<String, Object>> instructions = List.of();

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    ApplicationContext context;

    private final CountDownLatch methodEnded = new CountDownLatch(1);


    @AfterEach
    void tearDown() {
        methodEnded.countDown();
    }


    @Test
    @Order(1)
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("줄을 남기고, 기동이 넣은 줄을 고치고 지우고, 검사 메서드가 끝난 뒤 백그라운드 작업이 줄을 쓴다")
    void leavesRowsAndChangesSeededRows() {
        LEFT.clear();
        instructions = instructionRows();
        assertThat(instructions).as("기동이 지시문을 넣어야 이 검사가 뜻이 있다").hasSizeGreaterThanOrEqualTo(2);
        saveUser();
        jdbc.update("UPDATE memory SET title = 'changed' WHERE id = ?", instructions.getFirst().get("id"));
        jdbc.update("DELETE FROM memory_revision WHERE memory_id = ?", instructions.getLast().get("id"));
        jdbc.update("DELETE FROM memory WHERE id = ?", instructions.getLast().get("id"));
        backgroundTasks.start("late-writer", () -> {
            awaitMethodEnd();
            saveUser();
        });
    }


    @Test
    @Order(2)
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("앞 검사가 남긴 줄과 요청 밖 작업이 늦게 쓴 줄은 없고, 기동이 넣은 줄은 고치기 전 그대로 있다")
    void seesNoLeftRowsAndSeededRowsAsBefore() {
        assumeTrue(!LEFT.isEmpty(), "앞 순서의 검사와 함께 돌아야 한다");

        assertThat(LEFT).as("앞 검사가 두 줄을 모두 써야 이 검사가 뜻이 있다").hasSize(2);
        assertThat(LEFT).noneMatch(email -> users.findByEmail(email).isPresent());
        assertThat(instructionRows()).isEqualTo(instructions);
    }


    @Test
    @Order(3)
    @Transactional
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("되돌리는 트랜잭션 검사가 그 트랜잭션과 따로 커밋한 트랜잭션에 줄을 하나씩 쓴다")
    void leavesCommittedRowBesideRolledBackTransaction() {
        LEFT.clear();
        saveUser();
        TransactionTemplate separate = new TransactionTemplate(transactions);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        separate.executeWithoutResult(status -> saveUser());
    }


    @Test
    @Order(4)
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("트랜잭션 검사가 되돌린 줄과 따로 커밋한 줄이 모두 없다")
    void seesNoRowsOfTransactionalTest() {
        assumeTrue(!LEFT.isEmpty(), "앞 순서의 검사와 함께 돌아야 한다");

        assertThat(LEFT).as("앞 검사가 두 줄을 모두 써야 이 검사가 뜻이 있다").hasSize(2);
        assertThat(LEFT).noneMatch(email -> users.findByEmail(email).isPresent());
    }


    /**
     * MySQL 검사는 컨텍스트 둘이 DB 하나를 함께 쓴다. {@link ConnectorExecutionClaimTestSupport} 의 컨텍스트에는 이 리스너가 없어, 그
     * 검사가 시작하며 지시문을 다시 채우면 줄 번호가 여기서 뜬 기준 상태와 달라진 채 남는다.
     */
    @Test
    @Order(5)
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("같은 DB 를 쓰는 다른 컨텍스트의 검사가 시작해도 기동이 넣은 지시문 줄은 그대로다")
    void keepsSeededRowsWhenAnotherContextStartsTest() throws InterruptedException {
        List<Map<String, Object>> before = instructionRows();
        assertThat(before).as("기동이 지시문을 넣어야 이 검사가 뜻이 있다").isNotEmpty();

        try (GenericApplicationContext another = new GenericApplicationContext(context)) {
            another.refresh();
            IntegrationTestIsolation.beforeTest(another, getClass());
        }

        assertThat(instructionRows()).isEqualTo(before);
    }


    private void saveUser() {
        String email = "cleanup-" + UUID.randomUUID() + "@example.com";
        users.saveAndFlush(AppUser.of(email, email, 1L, UserRole.MEMBER));
        LEFT.add(email);
    }


    private List<Map<String, Object>> instructionRows() {
        return jdbc.queryForList("SELECT * FROM memory WHERE collection = 'instructions' ORDER BY id");
    }


    private void awaitMethodEnd() {
        try {
            methodEnded.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
