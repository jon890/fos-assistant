// 코드 규칙: rule-50. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemorySearchCandidates;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.ExpectedTurn;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.TurnCounts;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.infra.QualityModelCallStore;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.testsupport.MysqlTestDatabase;
import com.bifos.assistant.testsupport.RepositoryQuerySweep;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * Flyway 로 만든 실제 MySQL 스키마에서 모든 저장소 쿼리를 한 번씩 실행한다.
 *
 * <p>다른 검사는 H2 에서 돌아 MySQL 만 거절하는 쿼리(정렬 규칙 섞임, 없는 함수, 예약어, 문법)를 통과시킨다. 줄이 없어도 MySQL 은
 * 그런 쿼리를 거절하므로 줄이 있든 없든 실행한다. 쿼리가 실행되는지만 보고 결과 값은 보지 않는다.
 *
 * <p>공유 MySQL 컨텍스트를 쓴다. 따로 띄우면 JVM 마다 기동이 한 번(CI 에서 35~88초) 더 든다. 메서드마다 롤백해 다른 검사가
 * 남긴 줄을 바꾸지 않는다.
 *
 * <p>저장소 인터페이스 밖에서 만드는 쿼리는 저장소 빈에서 찾지 못하므로 이 클래스에 직접 더한다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RepositoryQueryMysqlTest {

    /** 실행하지 않을 메서드다. 더할 때는 그 줄에 까닭을 주석으로 적는다. 건너뛴 메서드는 검사되지 않은 채 통과로 보인다. */
    private static final Set<String> EXCLUDED = Set.of(
        // 작업 기록 저장소는 바꾸는 길을 막으려고 저장 메서드를 직접 선언한다. 질의가 아니라 엔티티 저장이고, 엔티티와 MySQL 스키마는
        // 이 테스트의 ddl-auto=validate 가 맞춰 본다.
        "WorkLogRepository.saveAndFlush",
        // 있는 사용자가 있어야 외래 키를 지난다. UserSiteListsMysqlTest 가 실제 사용자로 돌린다.
        "SiteNoticeRepository.addIfAbsent",
        "PurchaseReachRepository.raise");

    private static final String BASE_PACKAGE = "com.bifos.assistant";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MemoryRepository memoryRepository;

    @Autowired
    private MemorySearchCandidates searchCandidates;

    @Autowired
    private JdbcTemplate jdbc;

    private RepositoryQuerySweep.Result result;


    @BeforeAll
    void runEveryRepositoryMethod() {
        result = new RepositoryQuerySweep(context, transactionManager).run(EXCLUDED);
    }


    @Test
    @DisplayName("모든 저장소 메서드가 실제 MySQL 에서 실행된다")
    void executesEveryRepositoryMethod() {
        List<String> failures = result.failures().stream()
            .map(failure -> failure.method() + ": " + rootCause(failure.cause()).getMessage())
            .toList();

        assertThat(failures).as("실제 MySQL 에서 실패한 저장소 메서드").isEmpty();
    }


    @Test
    @DisplayName("실행하지 못한 메서드가 없다")
    void leavesNoMethodUnexecuted() {
        assertThat(result.unsupported())
            .as("인자를 만들지 못한 메서드. RepositoryQuerySweep 에 그 타입의 값을 더한다")
            .isEmpty();
        assertThat(result.staleExclusions()).as("제외 목록에 있는데 저장소에 없는 메서드").isEmpty();
    }


    @Test
    @DisplayName("저장소를 빠뜨리지 않았다")
    void findsEveryRepository() {
        Set<String> expected = context.getBeansOfType(Repository.class).values().stream()
            .flatMap(bean -> Arrays.stream(bean.getClass().getInterfaces()))
            .filter(type -> Repository.class.isAssignableFrom(type)
                && type.getPackageName().startsWith(BASE_PACKAGE))
            .map(Class::getSimpleName)
            .collect(Collectors.toSet());

        assertThat(expected).as("문맥에서 찾은 저장소 빈").isNotEmpty();
        assertThat(result.repositories()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(result.executed()).contains("ExecutionEventRepository.findUnscheduledChildren");
        assertThat(result.repositories()).contains("MediaObservationRepository");
        assertThat(result.executed())
            .contains(
                "MediaObservationRepository.findFirstByAttachmentIdOrderByRevisionDesc",
                "MediaObservationRepository.deleteForAttachment",
                "MediaObservationRepository.deleteForConversation",
                "MediaObservationRepository.findCleanupCandidates",
                "MediaObservationRepository.findByAttachmentIdAndRequestId",
                "TaskKnowledgeRepository.record");
    }


    @Test
    @DisplayName("일의 열쇠로 브라우저를 찾는 조회가 실제 MySQL 에서 실행된다")
    void executesBrowserLookupByWork() {
        assertThatCode(() -> context.getBean(UserBrowserRepository.class).find(new BrowserKey(1L, "turn:1"))).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("MemoryQueries 의 조건이 실제 MySQL 에서 실행된다")
    void executesMemorySpecifications() {
        MemoryRetrieval retrieval = MemoryRetrieval.values()[0];
        List<Specification<Memory>> specifications = List.of(
            MemoryQueries.readableBy(1L),
            MemoryQueries.listedFor(1L),
            MemoryQueries.injectable(1L, retrieval, null),
            MemoryQueries.injectable(1L, retrieval, Set.of("core")),
            MemoryQueries.activePersonalTopics(1L, null),
            MemoryQueries.activePersonalTopics(1L, Set.of("core")),
            MemoryQueries.activePersonalTopics(1L, Set.of("core")).and(MemoryQueries.exceptNextStepHabits()));

        for (int i = 0; i < specifications.size(); i++) {
            Specification<Memory> specification = specifications.get(i);
            assertThatCode(() -> memoryRepository.findAll(specification))
                .as("%d번째 조건", i + 1)
                .doesNotThrowAnyException();
        }
        assertThatCode(() -> searchCandidates.candidatesFor(1L, Set.of("core"), UnaryOperator.identity()))
            .doesNotThrowAnyException();
        assertThatCode(() -> searchCandidates.candidatesFor(1L, null, UnaryOperator.identity()))
            .doesNotThrowAnyException();
    }


    @Test
    @Transactional
    @DisplayName("품질 평가의 루트와 자식을 찾고 MySQL에서 호출 합과 종료 수를 읽어 임시 기록을 비운다")
    void countsQualityModelCalls() {
        Instant started = Instant.parse("2026-12-01T00:00:00Z");
        Long groupId = 1L;
        String profile = "quality-mysql";
        AppUserRepository users = context.getBean(AppUserRepository.class);
        AppUser user = users.saveAndFlush(AppUser.of("quality-mysql@example.test", "평가 사용자", groupId, UserRole.MEMBER));
        users.markEvaluation(user.id(), started);
        EvalRunStore runs = context.getBean(EvalRunStore.class);
        QualityRun quality = runs.save(QualityRun.startEval(groupId, QualityRunTrigger.ADMIN, 0,
            EvalResult.started(null, List.of()), started));
        String root = RunSession.newQualitySessionId(quality.publicId());
        AgentExecution execution = context.getBean(AgentExecutionRepository.class).saveAndFlush(AgentExecution.builder()
            .userId(user.id()).profileName(profile).hermesSessionId(root).hermesRunId("run_quality_mysql")
            .costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.SUCCEEDED).timing(started, started.plusSeconds(5)).build());
        String child = "quality-mysql-child";
        HermesSessionBindingRepository bindings = context.getBean(HermesSessionBindingRepository.class);
        Long bindingId = bindings.saveAndFlush(HermesSessionBinding.of(profile, child, execution, root, root)).id();
        bindings.recordStopOnly(bindingId, started.plusSeconds(3));

        long observed = started.plusSeconds(1).toEpochMilli();
        String rootTurn = Sha256.hex("mysql-root-turn");
        String childTurn = Sha256.hex("mysql-child-turn");
        ModelCallNotice firstCall = new ModelCallNotice(root, root, rootTurn, observed, 1, null, null);
        ModelCallNotice childCall = new ModelCallNotice(root, child, childTurn, observed, 1, null, null);
        QualityModelCallStore store = context.getBean(QualityModelCallStore.class);
        assertThat(store.executionId(groupId, profile, firstCall)).contains(execution.id());
        assertThat(store.executionId(groupId, profile, childCall)).contains(execution.id());

        store.record(quality.publicId(), execution.id(), firstCall);
        store.record(quality.publicId(), execution.id(), new ModelCallNotice(root, root, rootTurn, observed, 2, null, null));
        store.record(quality.publicId(), execution.id(), new ModelCallNotice(root, root, rootTurn, observed, 0, 2, null));
        store.record(quality.publicId(), execution.id(), childCall);
        // 순번은 JPA 가 적으므로 SQL 로 읽기 전에 반영한다
        context.getBean(AgentExecutionRepository.class).flush();

        String prefix = RunSession.qualityPrefix(quality.publicId());
        ModelCallCoverage coverage = store.coverage(quality.publicId(), prefix);
        assertThat(coverage.expected()).containsExactlyInAnyOrder(
            new ExpectedTurn(execution.id(), root, true), new ExpectedTurn(execution.id(), child, true));
        assertThat(coverage.received()).containsExactlyInAnyOrder(
            new TurnCounts(execution.id(), root, 2, 2, 2), new TurnCounts(execution.id(), child, 1, 1, null));
        store.clear(quality.publicId());
        assertThat(store.coverage(quality.publicId(), prefix).received()).isEmpty();
    }


    @Test
    @DisplayName("한국 시간대의 JVM 에서 새로 연 MySQL 연결로도 품질 평가의 호출 시각에 돌던 루트 실행을 찾는다")
    void findsQualityRootExecutionInSeoulTimeZone() throws SQLException {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        // 드라이버는 연결할 때의 시간대를 기억한다. 연결 풀을 쓰면 다른 검사가 한국 시간대의 연결을 받을 수 있어 이 검사만의 연결을 연다.
        MysqlTestDatabase database = MysqlTestDatabase.shared();
        try (Connection connection = DriverManager.getConnection(database.url(), database.username(), database.password())) {
            connection.setAutoCommit(false);
            try (Session session = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class)
                .withOptions().connection(connection).openSession()) {
                assertFindsRootExecution(session, JdbcClient.create(new SingleConnectionDataSource(connection, true)));
            } finally {
                connection.rollback();
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }


    private static void assertFindsRootExecution(Session session, JdbcClient jdbc) {
        Instant started = Instant.parse("2026-12-01T00:00:00Z");
        // 드라이버가 정말 한국 시간대로 바꾸는 연결인지 먼저 본다. 아니면 아래 조회는 결함이 있어도 통과한다.
        assertThat(jdbc.sql("select cast(? as char)").param(Timestamp.from(started)).query(String.class).single())
            .as("드라이버가 바꾼 시각").startsWith("2026-12-01 09:00:00");

        String profile = "quality-mysql-seoul";
        String root = RunSession.newQualitySessionId(UUID.randomUUID());
        session.beginTransaction();
        try {
            AppUser user = AppUser.of("quality-seoul@example.test", "평가 사용자", 1L, UserRole.MEMBER);
            session.persist(user);
            session.flush();
            jdbc.sql("update app_user set evaluation = true where id = ?").param(user.id()).update();
            AgentExecution execution = AgentExecution.builder()
                .userId(user.id()).profileName(profile).hermesSessionId(root).hermesRunId("run_quality_seoul")
                .costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.SUCCEEDED).timing(started, started.plusSeconds(5)).build();
            session.persist(execution);
            session.flush();
            ModelCallNotice call = new ModelCallNotice(root, root, Sha256.hex("seoul-turn"),
                started.plusSeconds(1).toEpochMilli(), 1, null, null);

            assertThat(new QualityModelCallStore(jdbc, session).executionId(1L, profile, call)).contains(execution.id());
        } finally {
            session.getTransaction().rollback();
        }
    }


    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }


    @Test
    @Transactional
    @DisplayName("종류를 JSON 배열로 넣고 전용 UPDATE 로 바꾸거나 비우며, 판 번호와 고친 때는 그대로 둔다")
    void updatesMemoryKinds() {
        Instant at = Instant.parse("2026-12-25T00:00:00Z");
        Memory saved = memoryRepository.saveAndFlush(Memory.remembered(
            1L, "제목", "본문", new MemoryPlacement("core", MemoryRetrieval.SEARCH), null, at).kinds(new MemoryKinds(List.of(MemoryKind.CAREER))));
        String stored = "SELECT JSON_EXTRACT(kinds, '$') FROM memory WHERE id = ? AND revision = 1 AND updated_at = ?";
        Timestamp updatedAt = jdbc.queryForObject("SELECT updated_at FROM memory WHERE id = ?", Timestamp.class, saved.id());
        assertThat(jdbc.queryForObject(stored, String.class, saved.id(), updatedAt)).isEqualTo("[\"career\"]");

        assertThat(memoryRepository.updateKinds(saved.id(), new MemoryKinds(List.of(MemoryKind.STUDY, MemoryKind.RESUME)))).isEqualTo(1);
        assertThat(jdbc.queryForObject(stored, String.class, saved.id(), updatedAt)).isEqualTo("[\"resume\", \"study\"]");

        memoryRepository.updateKinds(saved.id(), MemoryKinds.NONE);
        assertThat(jdbc.queryForObject("SELECT kinds IS NULL FROM memory WHERE id = ?", Boolean.class, saved.id())).isTrue();
    }
}
