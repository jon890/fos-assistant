package com.bifos.assistant.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.crypto.application.dto.BackfillDirection;
import com.bifos.assistant.notification.application.NotificationPlaintextBackfill;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 키를 넣기 전에 저장한 알림의 제목과 본문을 조금씩 암호화하고, 되돌릴 때 평문으로 되돌리는지 확인한다(ADR-20261008 / data-encryption). */
@BackendIntegrationTest
class NotificationPlaintextBackfillTest {

    private static final long OWNER = 972_001L;
    private static final String TITLE = "평문-표식-7201 병원 예약";
    private static final String BODY = "평문-표식-7202 내일 오전 10시 진료";
    private static final int ALL = 100_000;

    @Autowired
    NotificationPlaintextBackfill backfill;

    @Autowired
    NotificationService service;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;


    @BeforeEach
    void setUp() {
        notifications.deleteAll();
    }


    @AfterEach
    void tearDown() {
        notifications.deleteAll();
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("평문 알림의 제목과 본문이 암호화되고 다시 돌려도 바뀌지 않으며 읽으면 평문이다")
    void sealsPlainNotificationAndStaysStable() {
        Long id = plainNotification(TITLE, BODY);

        assertThat(backfill.run(BackfillDirection.SEAL, ALL)).isEqualTo(1);

        Map<String, Object> row = rowOf(id);
        assertThat((String)row.get("TITLE")).startsWith("v1.").doesNotContain("평문-표식");
        assertThat((String)row.get("BODY")).startsWith("v1.").doesNotContain("평문-표식");
        assertThat(row.get("CONTENT_KEY_ID")).isNotNull();
        assertThat(notifications.findById(id).orElseThrow().title()).isEqualTo(TITLE);
        assertThat(notifications.findById(id).orElseThrow().body()).isEqualTo(BODY);

        assertThat(backfill.run(BackfillDirection.SEAL, ALL)).isZero();
        assertThat(rowOf(id).get("TITLE")).isEqualTo(row.get("TITLE"));
    }


    @Test
    @DisplayName("한 번에 고치는 줄 수는 배치 크기까지다")
    void sealsOnlyBatchSizeRowsPerRun() {
        Long first = plainNotification(TITLE, BODY);
        Long second = plainNotification("평문-표식-7203 둘", BODY);
        Long third = plainNotification("평문-표식-7204 셋", "");

        assertThat(backfill.run(BackfillDirection.SEAL, 2)).isEqualTo(2);
        assertThat(rowOf(third).get("CONTENT_KEY_ID")).isNull();

        assertThat(backfill.run(BackfillDirection.SEAL, 2)).isEqualTo(1);
        assertThat(rowOf(first).get("CONTENT_KEY_ID")).isNotNull();
        assertThat(rowOf(second).get("CONTENT_KEY_ID")).isNotNull();
        assertThat(rowOf(third).get("CONTENT_KEY_ID")).isNotNull();
        assertThat(notifications.findById(third).orElseThrow().body()).isEmpty();
    }


    @Test
    @DisplayName("UNSEAL 이면 암호문 알림이 평문과 빈 key 칸으로 돌아가고 OFF 이면 돌지 않는다")
    void unsealRestoresPlaintext() {
        Long id = plainNotification(TITLE, BODY);
        backfill.run(BackfillDirection.SEAL, ALL);
        assertThat(rowOf(id).get("CONTENT_KEY_ID")).isNotNull();

        assertThat(backfill.run(BackfillDirection.OFF, ALL)).isZero();
        assertThat(rowOf(id).get("CONTENT_KEY_ID")).isNotNull();

        backfill.run(BackfillDirection.UNSEAL, ALL);

        Map<String, Object> row = rowOf(id);
        assertThat(row.get("TITLE")).isEqualTo(TITLE);
        assertThat(row.get("BODY")).isEqualTo(BODY);
        assertThat(row.get("CONTENT_KEY_ID")).isNull();
        assertThat(notifications.findById(id).orElseThrow().title()).isEqualTo(TITLE);
    }


    @Test
    @DisplayName("이미 암호문인 알림은 건너뛰고 평문 알림만 고친다")
    void skipsAlreadySealedRows() {
        Long sealed = new TransactionTemplate(transactionManager)
            .execute(status -> service.notify(OWNER, NotificationKind.TASK_FAILED, TITLE, NoticeBody.label(BODY), null))
            .id();
        Map<String, Object> before = rowOf(sealed);
        Long plain = plainNotification("평문-표식-7205 옛 알림", BODY);

        assertThat(backfill.run(BackfillDirection.SEAL, ALL)).isEqualTo(1);

        assertThat(rowOf(sealed)).isEqualTo(before);
        assertThat(rowOf(plain).get("CONTENT_KEY_ID")).isNotNull();
    }


    @Test
    @DisplayName("배치가 암호화하기 전에 읽어 둔 알림을 읽음으로 표시해도 두 칸은 암호문으로 남는다")
    void markReadOfStaleEntityKeepsSealedText() {
        Long id = plainNotification(TITLE, BODY);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Notification stale = notifications.findById(id).orElseThrow();
            assertThat(stale.contentKeyId()).isNull();
            // 다른 트랜잭션에서 배치가 이 줄을 먼저 암호화한다
            assertThat(backfill.run(BackfillDirection.SEAL, ALL)).isEqualTo(1);
            stale.markRead(Instant.parse("2026-12-03T00:00:00Z"));
            notifications.saveAndFlush(stale);
        });

        Map<String, Object> row = rowOf(id);
        assertThat((String)row.get("TITLE")).startsWith("v1.");
        assertThat((String)row.get("BODY")).startsWith("v1.");
        assertThat(row.get("CONTENT_KEY_ID")).isNotNull();
        assertThat(row.get("READ_AT")).isNotNull();
        assertThat(notifications.findById(id).orElseThrow().title()).isEqualTo(TITLE);
    }


    /** 서비스로 만든 알림을 키를 넣기 전에 저장한 옛 줄처럼 평문과 빈 key 칸으로 돌린다. */
    private Long plainNotification(String title, String body) {
        Long id = new TransactionTemplate(transactionManager)
            .execute(status -> service.notify(OWNER, NotificationKind.TASK_FAILED, "임시 제목", NoticeBody.label("임시 본문"), null))
            .id();
        jdbc.update("UPDATE notification SET title = ?, body = ?, content_key_id = NULL WHERE id = ?", title, body, id);
        return id;
    }


    private Map<String, Object> rowOf(Long id) {
        return jdbc.queryForMap("SELECT title, body, content_key_id, read_at FROM notification WHERE id = ?", id);
    }
}
