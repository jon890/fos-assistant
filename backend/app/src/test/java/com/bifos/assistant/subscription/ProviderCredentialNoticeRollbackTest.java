package com.bifos.assistant.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.subscription.application.port.CredentialNotice;
import com.bifos.assistant.subscription.application.service.CredentialOwnerNotices;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 토큰 칸을 바꾼 뒤 알림 저장이 실패하면 칸 변경과 알림 행이 함께 되돌아가는지 본다.
 *
 * <p>알림은 저장한 뒤 예외를 낸다. 별도 트랜잭션으로 옮기거나 예외를 삼키면 상태나 알림 행이 남는다.
 */
@BackendIntegrationTest
class ProviderCredentialNoticeRollbackTest {

    private static final String PROVIDER = "personal-sub";
    private static final String REVISION = "rev-rollback";
    private static final Instant SAVED_AT = Instant.parse("2026-12-02T01:00:00Z");

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    CredentialOwnerNotices ownerNotices;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private Long userId;


    @BeforeEach
    void setUp() {
        userId = users.save(AppUser.of("rollback-" + UUID.randomUUID() + "@example.com", "구독", 1L, UserRole.MEMBER)).id();
        store.put(userId, ProviderCredential.saved(PROVIDER, 1L, "sealed", "sk-a", SAVED_AT, REVISION));
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM notification WHERE user_id = ?", userId);
        users.deleteById(userId);
    }


    @Test
    @DisplayName("알림을 저장한 뒤 예외가 나면 거절 상태와 알림 행이 함께 되돌아간다")
    void rollsBackRejectionWhenNoticeFails() {
        assertThatThrownBy(() -> store.markRejected(
            userId, PROVIDER, REVISION, failing(ownerNotices.rejected("거절", NoticeBody.sentence("거절됐어요.", "거절됐어.")))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("notification save failed");

        assertUnchanged();
    }


    @Test
    @DisplayName("알림을 저장한 뒤 예외가 나면 만료 알림 시각과 알림 행이 함께 되돌아간다")
    void rollsBackExpiryNoticeWhenNoticeFails() {
        assertThatThrownBy(() -> store.markExpiryNoticed(
            userId, PROVIDER, REVISION, failing(ownerNotices.expiring("만료", NoticeBody.sentence("곧 끝나요.", "곧 끝나.")))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("notification save failed");

        assertUnchanged();
    }


    /** 알림을 저장한 다음 예외를 낸다. 같은 트랜잭션이면 알림 행도 되돌아간다. */
    private CredentialNotice failing(CredentialNotice notice) {
        return userId -> {
            notice.send(userId);
            throw new IllegalStateException("notification save failed");
        };
    }


    private void assertUnchanged() {
        TransactionTemplate read = new TransactionTemplate(transactionManager);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.executeWithoutResult(status -> {
            ProviderCredential stored = store.read(userId).find(PROVIDER).orElseThrow();
            assertThat(stored.state()).isEqualTo(CredentialState.ACTIVE);
            assertThat(stored.revision()).isEqualTo(REVISION);
            assertThat(stored.rejectedNoticeAt()).isNull();
            assertThat(stored.expiryNoticeAt()).isNull();
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ?", Long.class, userId);
            assertThat(count).isZero();
        });
    }
}
