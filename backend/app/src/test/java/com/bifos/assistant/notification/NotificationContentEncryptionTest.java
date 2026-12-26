package com.bifos.assistant.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 알림의 제목과 본문이 저장할 때 암호화되고, 옮기거나 받는 사람을 바꾼 암호문은 풀리지 않는지 확인한다(ADR-20261008 / data-encryption). */
@BackendIntegrationTest
class NotificationContentEncryptionTest {

    private static final long OWNER = 971_001L;
    private static final long OTHER = 971_002L;
    private static final String TITLE = "평문-표식-7101 병원 예약";
    private static final String BODY = "평문-표식-7102 내일 오전 10시 진료";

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
    @DisplayName("만든 알림의 제목과 본문은 데이터베이스에 암호문이고 목록과 다시 읽은 알림은 평문이다")
    void createdNotificationIsCiphertextInDatabaseAndPlaintextWhenRead() {
        Notification created = notify(OWNER, TITLE, BODY);

        assertThat(created.title()).isEqualTo(TITLE);
        assertThat(created.body()).isEqualTo(BODY);
        Map<String, Object> row = rowOf(created.id());
        assertThat((String)row.get("TITLE")).startsWith("v1.").doesNotContain("평문-표식");
        assertThat((String)row.get("BODY")).startsWith("v1.").doesNotContain("평문-표식");
        assertThat(row.get("CONTENT_KEY_ID")).isNotNull();

        Notification reloaded = notifications.findById(created.id()).orElseThrow();
        assertThat(reloaded.title()).isEqualTo(TITLE);
        assertThat(reloaded.body()).isEqualTo(BODY);
        Notification listed = service.page(user(OWNER), null, 10).items().getFirst();
        assertThat(listed.title()).isEqualTo(TITLE);
        assertThat(listed.body()).isEqualTo(BODY);
    }


    @Test
    @DisplayName("빈 본문도 암호문으로 저장하고 읽으면 빈 글이다")
    void emptyBodyIsSealedToo() {
        Notification created = notify(OWNER, TITLE, "");

        assertThat((String)rowOf(created.id()).get("BODY")).startsWith("v1.");
        assertThat(notifications.findById(created.id()).orElseThrow().body()).isEmpty();
    }


    @Test
    @DisplayName("읽음으로 표시해도 두 칸은 암호문 그대로다")
    void markReadKeepsCiphertext() {
        Notification created = notify(OWNER, TITLE, BODY);
        Map<String, Object> before = rowOf(created.id());

        service.markRead(user(OWNER), created.publicId());

        Map<String, Object> after = rowOf(created.id());
        assertThat(after.get("TITLE")).isEqualTo(before.get("TITLE"));
        assertThat(after.get("BODY")).isEqualTo(before.get("BODY"));
        assertThat(after.get("CONTENT_KEY_ID")).isEqualTo(before.get("CONTENT_KEY_ID"));
    }


    @Test
    @DisplayName("두 칸의 암호문을 맞바꾸거나 다른 줄로 옮기거나 받는 사람을 바꾸면 읽을 수 없는 알림이다")
    void movedCiphertextOrChangedOwnerIsUnreadable() {
        Long first = notify(OWNER, TITLE, BODY).id();
        Long second = notify(OWNER, "평문-표식-7103 둘째", "평문-표식-7104 둘째 본문").id();
        Map<String, Object> firstRow = rowOf(first);
        jdbc.update("UPDATE notification SET title = ? WHERE id = ?", firstRow.get("TITLE"), second);
        jdbc.update("UPDATE notification SET body = ? WHERE id = ?", firstRow.get("TITLE"), first);
        dataKeys.forgetCachedKeys();

        assertThat(notifications.findById(second).orElseThrow().title()).isEqualTo(Notification.UNREADABLE_CONTENT);
        assertThat(notifications.findById(first).orElseThrow().body()).isEqualTo(Notification.UNREADABLE_CONTENT);
        assertThat(notifications.findById(first).orElseThrow().title()).isEqualTo(TITLE);

        jdbc.update("UPDATE notification SET user_id = ? WHERE id = ?", OTHER, first);
        dataKeys.forgetCachedKeys();
        assertThat(notifications.findById(first).orElseThrow().title()).isEqualTo(Notification.UNREADABLE_CONTENT);
    }


    @Test
    @DisplayName("key 칸이 비어 있는 옛 줄은 평문으로 읽힌다")
    void legacyRowWithoutKeyReadsAsPlaintext() {
        Long id = notify(OWNER, TITLE, BODY).id();

        jdbc.update("UPDATE notification SET title = ?, body = ?, content_key_id = NULL WHERE id = ?", "옛 제목", "옛 본문", id);

        Notification reloaded = notifications.findById(id).orElseThrow();
        assertThat(reloaded.title()).isEqualTo("옛 제목");
        assertThat(reloaded.body()).isEqualTo("옛 본문");
    }


    private Notification notify(long userId, String title, String body) {
        return new TransactionTemplate(transactionManager)
            .execute(status -> service.notify(userId, NotificationKind.TASK_FAILED, title, NoticeBody.label(body), null));
    }


    private Map<String, Object> rowOf(Long id) {
        return jdbc.queryForMap("SELECT title, body, content_key_id FROM notification WHERE id = ?", id);
    }


    private static CurrentUser user(long id) {
        return new CurrentUser(id, id + "@example.com", "사용자", 1L, UserRole.MEMBER);
    }
}
