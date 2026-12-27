package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraft;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftAsset;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftRevision;
import com.bifos.assistant.chat.delivery.domain.DeliveryItem;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.usage.responsetime.domain.PrepBreakdown;
import com.bifos.assistant.usage.responsetime.domain.PrepPart;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeRecord;
import com.bifos.assistant.usage.responsetime.domain.RoundTripSummary;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hibernate 의 JSON 매핑으로 읽고 쓰는 글자 칸의 저장 모양을 고정한다. 저장된 글을 매핑이 읽지 못하면 그 줄 전체를 읽지 못한다.
 *
 * <p>상수의 글은 변환기가 쓰던 글 그대로다. 테스트 스키마는 엔티티로 만들어 칸 타입과 제약이 마이그레이션과 다르므로 MySQL 에서도 돈다.
 */
@BackendIntegrationTest
@Transactional
@MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
class JsonColumnMappingTest {

    private static final Instant NOW = Instant.parse("2030-01-02T03:04:05Z");
    /** 유효한 초안은 본문의 key 번호가 있어야 한다. 이 검사는 본문을 풀지 않는다. */
    private static final Long KEY_ID = 1L;
    private static final String IDS = "[31,4000000000]";
    private static final String SKILLS = "[{\"name\":\"demo-runner\",\"reasons\":[\"terminal_off\"]}]";
    private static final String ITEMS = "{\"version\":1,\"items\":[{\"source\":\"DELEGATION\",\"resultKey\":\"31\"},{\"source\":\"WORK\",\"resultKey\":\"work-7\"}]}";
    private static final String RETRIED = ITEMS.substring(0, ITEMS.length() - 1) + ",\"earlierRuns\":[5]}";
    private static final String ASSETS = "[{\"position\":0,\"attachmentId\":7,\"sourceFingerprint\":\"ab\",\"observationId\":null,\"observationRevision\":null},"
        + "{\"position\":3,\"attachmentId\":8,\"sourceFingerprint\":\"cd\",\"observationId\":9,\"observationRevision\":2}]";
    private static final List<ContentDraftAsset> ASSET_VALUES = List.of(new ContentDraftAsset(0, 7L, "ab", null, null),
        new ContentDraftAsset(3, 8L, "cd", 9L, 2L));

    @Autowired
    EntityManager entityManager;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ResultDeliveryRepository deliveries;

    private Statistics statistics;
    private boolean enabledBefore;
    JpaAuditingEntityFixtures.Fixture fixture;
    private Long task;
    private Long capture;
    private Long binding;
    private Long delivery;
    private Long revision;


    @BeforeEach
    void setUp() {
        statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        enabledBefore = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        fixture = JpaAuditingEntityFixtures.persistAll(entityManager);
        Task watch = Task.watch(fixture.user().id(), fixture.agent().id(), "지켜보기", "지시", List.of());
        watch.reschedule(TriggerType.ONCE, null, NOW, NOW);
        entityManager.persist(watch);
        ContentDraftRevision draft = new ContentDraftRevision(row(ContentDraft.class).id(), 1, NOW, "본문", KEY_ID, List.of());
        entityManager.persist(draft);
        entityManager.flush();
        task = watch.id();
        capture = row(MemoryCapture.class).id();
        binding = fixture.binding().id();
        delivery = row(ResultDelivery.class).id();
        revision = draft.id();
    }


    @AfterEach
    void tearDown() {
        statistics.setStatisticsEnabled(enabledBefore);
    }


    @Test
    @DisplayName("변환기가 쓰던 글을 같은 값으로 읽고, 읽기만 하거나 같은 값을 다시 적으면 UPDATE 가 없어 글이 그대로다")
    void readsStoredTextWithoutUpdate() {
        store();

        assertThat(updatesWhile(() -> {
            assertThat(find(Task.class, task).requestMessageIds()).containsExactly(31L, 4_000_000_000L);
            assertThat(find(MemoryCapture.class, capture).replacedMemoryIds()).containsExactly(31L, 4_000_000_000L);
            assertThat(find(ConnectorBinding.class, binding).skippedSkills()).containsExactly(skill("demo-runner"));
            assertThat(find(ResultDelivery.class, delivery).items()).containsExactly(new DeliveryItem("DELEGATION", "31"), new DeliveryItem("WORK", "work-7"));
            assertThat(find(ResultDelivery.class, delivery).attemptedBefore(5L)).isTrue();
            assertThat(find(ContentDraftRevision.class, revision).assets()).isEqualTo(ASSET_VALUES);
        })).isZero();
        assertThat(updatesWhile(() -> record(List.of(31L, 4_000_000_000L), "demo-runner"))).isZero();

        assertThat(text("task", "request_message_ids", task)).isEqualTo(IDS);
        assertThat(text("memory_capture", "replaced_memory_ids", capture)).isEqualTo(IDS);
        assertThat(text("agent_connector_binding", "skipped_skills", binding)).isEqualTo(SKILLS);
        assertThat(text("result_delivery", "items_json", delivery)).isEqualTo(RETRIED);
        assertThat(text("content_draft_revision", "assets_json", revision)).isEqualTo(ASSETS);

        assertThat(updatesWhile(() -> record(List.of(1L), "other"))).as("다른 값이면 줄마다 UPDATE 가 난다").isEqualTo(3);
    }


    @Test
    @DisplayName("새로 쓰는 글의 모양은 변환기가 쓰던 글과 같고 빈 목록은 NULL 이다")
    void writesSameShape() {
        assertThat(text("task", "request_message_ids", task)).isNull();
        assertThat(text("memory_capture", "replaced_memory_ids", capture)).isNull();
        assertThat(text("agent_connector_binding", "skipped_skills", binding)).isNull();
        assertSameJson(text("result_delivery", "items_json", delivery), "{\"version\":1,\"items\":[]}");
        assertSameJson(text("content_draft_revision", "assets_json", revision), "[]");

        record(List.of(31L, 4_000_000_000L), "demo-runner");
        ResultDelivery opened = ResultDelivery.opened(fixture.conversation().id(),
            List.of(new DeliveryItem("DELEGATION", "31"), new DeliveryItem("WORK", "work-7")), null, NOW);
        entityManager.persist(opened);
        ContentDraftRevision draft = new ContentDraftRevision(row(ContentDraft.class).id(), 2, NOW, "본문", KEY_ID, ASSET_VALUES);
        entityManager.persist(draft);
        entityManager.flush();

        assertSameJson(text("task", "request_message_ids", task), IDS);
        assertSameJson(text("memory_capture", "replaced_memory_ids", capture), IDS);
        assertSameJson(text("agent_connector_binding", "skipped_skills", binding), SKILLS);
        assertSameJson(text("result_delivery", "items_json", opened.id()), ITEMS);
        assertSameJson(text("content_draft_revision", "assets_json", draft.id()), ASSETS);

        entityManager.clear();
        record(List.of(), null);
        entityManager.flush();
        assertThat(text("task", "request_message_ids", task)).isNull();
        assertThat(text("memory_capture", "replaced_memory_ids", capture)).isNull();
        assertThat(text("agent_connector_binding", "skipped_skills", binding)).isNull();
    }


    @Test
    @DisplayName("다시 전달하는 조건부 UPDATE 가 앞선 시도의 실행 번호를 더한 같은 모양을 쓴다")
    void claimRetryWritesEarlierRuns() {
        jdbc.update("UPDATE result_delivery SET items_json = ?, status = 'FAILED', last_attempt_execution_id = 5 WHERE id = ?", ITEMS, delivery);
        entityManager.clear();

        ResultDelivery before = find(ResultDelivery.class, delivery);
        assertThat(deliveries.claimRetry(delivery, List.of(DeliveryStatus.FAILED), 1, before.itemsForRetry(), null, NOW)).isEqualTo(1);

        assertSameJson(text("result_delivery", "items_json", delivery), RETRIED);
        assertThat(find(ResultDelivery.class, delivery).attemptedBefore(5L)).isTrue();
    }


    @Test
    @DisplayName("모르는 칸이 더 있는 글도 읽는다")
    void ignoresUnknownFields() {
        jdbc.update("UPDATE result_delivery SET items_json = ? WHERE id = ?",
            "{\"version\":1,\"later\":1,\"items\":[{\"source\":\"WORK\",\"resultKey\":\"1\",\"later\":2}]}", delivery);
        jdbc.update("UPDATE agent_connector_binding SET skipped_skills = '[{\"name\":\"demo\",\"later\":1}]' WHERE id = ?", binding);
        entityManager.clear();

        assertThat(find(ResultDelivery.class, delivery).items()).containsExactly(new DeliveryItem("WORK", "1"));
        assertThat(find(ConnectorBinding.class, binding).skippedSkills()).containsExactly(new SkippedSkill("demo", List.of()));
    }


    @Test
    @DisplayName("응답 시간 줄은 지금과 옛 모양의 준비 내역과 왕복 집계를 읽고, 없던 칸은 0 과 구별한다")
    void readsResponseTimeColumns() {
        Long execution = fixture.execution().id();
        jdbc.update("UPDATE agent_execution SET response_prep_json = ?, response_time_all_model_calls_json = ?,"
            + " response_time_tier_model_calls_json = ? WHERE id = ?",
            "{\"wait\":5,\"save\":12,\"context\":30,\"memory\":40,\"tier\":0,\"other\":13,\"total\":100}",
            "{\"perRunMedian\":3,\"durationMedianMs\":null,\"cacheReadTokens\":10,\"cacheInputTokens\":40,\"missingRuns\":1,\"cacheUnknownCalls\":2,"
                + "\"toolTimeMedianMs\":1200,\"toolTimeUnknownCalls\":0,\"describeRoundTrips\":null}",
            "{\"perRunMedian\":3,\"durationMedianMs\":90,\"cacheReadTokens\":10,\"cacheInputTokens\":40,\"missingRuns\":1,\"cacheUnknownCalls\":2}", execution);
        entityManager.clear();

        ResponseTimeRecord read = find(ResponseTimeRecord.class, execution);

        assertThat(read.prep()).isEqualTo(new PrepBreakdown(5L, null, 12L, 30L, 40L, 0L, 13, 100));
        assertThat(read.prep().part(PrepPart.SUMMARY)).isZero();
        assertThat(read.allModelCalls()).isEqualTo(new RoundTripSummary(3L, null, 10, 40, 1, 2, 1200L, 0, null));
        assertThat(read.tierModelCalls()).isEqualTo(new RoundTripSummary(3L, 90L, 10, 40, 1, 2, null, null, null));
    }


    /** H2 는 받은 글을 그대로 저장한다. */
    protected void assertSameJson(String stored, String expected) {
        assertThat(stored).isEqualTo(expected);
    }


    private void store() {
        jdbc.update("UPDATE task SET request_message_ids = ? WHERE id = ?", IDS, task);
        jdbc.update("UPDATE memory_capture SET replaced_memory_ids = ? WHERE id = ?", IDS, capture);
        jdbc.update("UPDATE agent_connector_binding SET skipped_skills = ? WHERE id = ?", SKILLS, binding);
        jdbc.update("UPDATE result_delivery SET items_json = ? WHERE id = ?", RETRIED, delivery);
        jdbc.update("UPDATE content_draft_revision SET assets_json = ? WHERE id = ?", ASSETS, revision);
        entityManager.clear();
    }


    /** 스킬 이름이 null 이면 빈 목록을 적는다. */
    private void record(List<Long> ids, String skill) {
        find(Task.class, task).changeRequest(ids);
        find(MemoryCapture.class, capture).replacing(ids);
        find(ConnectorBinding.class, binding).recordSkippedSkills(skill == null ? List.of() : List.of(skill(skill)));
    }


    private static SkippedSkill skill(String name) {
        return new SkippedSkill(name, List.of("terminal_off"));
    }


    private <T> T find(Class<T> type, Long id) {
        return entityManager.find(type, id);
    }


    private long updatesWhile(Runnable work) {
        long before = statistics.getEntityUpdateCount();
        work.run();
        entityManager.flush();
        return statistics.getEntityUpdateCount() - before;
    }


    private String text(String table, String column, Long id) {
        return jdbc.queryForObject("SELECT " + column + " FROM " + table + " WHERE id = ?", String.class, id);
    }


    private <T> T row(Class<T> type) {
        return fixture.rows().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }
}
