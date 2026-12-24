package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LogCapture;
import com.bifos.assistant.user.application.SiteNotices;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.SiteNoticeRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 사이트마다 한 번 보인 안내를 사용자 줄에 적는 것을 실제 DB 로 본다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 값은 합성이다. */
@BackendIntegrationTest
class SiteNoticesTest {

    @Autowired
    SiteNotices notices;
    @Autowired
    SiteNoticeRepository repository;
    @Autowired
    AppUserRepository users;
    @Autowired
    PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;
    private Long userId;


    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(transactionManager);
        userId = users.save(AppUser.of("site-notices-" + UUID.randomUUID() + "@example.com", "site-notices", 1L, UserRole.MEMBER)).id();
    }


    @AfterEach
    void tearDown() {
        users.deleteById(userId);
    }


    @Test
    @DisplayName("처음 더한 사이트만 돌려주고, 같은 사이트를 다시 더하면 빈 목록이며, 사용자가 없으면 빈 목록이다")
    void addsOnlyNewSites() {
        assertThat(add(List.of("coupang.com", "naver.com"))).containsExactly("coupang.com", "naver.com");
        assertThat(add(List.of("coupang.com"))).isEmpty();
        assertThat(add(List.of("coupang.com", "kakao.com"))).containsExactly("kakao.com");
        List<String> missing = transactions.execute(status -> notices.addKeep(Long.MAX_VALUE, List.of("coupang.com")));
        assertThat(missing).isEmpty();
    }


    @Test
    @DisplayName("약관 안내 칸(terms)과 모르는 칸은 그대로 두고 keep 목록에만 더한다")
    void keepsOtherFields() {
        transactions.executeWithoutResult(status -> repository.store(userId, "{\"terms\":[\"coupang.com\"],\"later\":1}"));

        assertThat(add(List.of("coupang.com"))).containsExactly("coupang.com");

        String json = transactions.execute(status -> repository.lockAndReadJson(userId).getFirst());
        assertThat(json).contains("\"terms\":[\"coupang.com\"]").contains("\"later\":1").contains("\"keep\":[\"coupang.com\"]");
    }


    @Test
    @DisplayName("약관 안내 칸(terms)에 더하면 keep 목록은 그대로 두고, 같은 사이트를 다시 더하면 빈 목록이다")
    void addsTermsBesideKeep() {
        assertThat(add(List.of("coupang.com"))).containsExactly("coupang.com");

        List<String> first = transactions.execute(status -> notices.addTerms(userId, List.of("coupang.com")));
        List<String> again = transactions.execute(status -> notices.addTerms(userId, List.of("coupang.com")));
        assertThat(first).containsExactly("coupang.com");
        assertThat(again).isEmpty();

        String json = transactions.execute(status -> repository.lockAndReadJson(userId).getFirst());
        assertThat(json).isEqualTo("{\"keep\":[\"coupang.com\"],\"terms\":[\"coupang.com\"]}");
    }


    @Test
    @DisplayName("두 트랜잭션이 같은 사이트를 함께 더하면 사용자 줄 잠금으로 한쪽만 더한 사이트로 받는다")
    void concurrentAddIsSeenOnce() throws Exception {
        CountDownLatch added = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<List<String>> first = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            List<String> result = notices.addKeep(userId, List.of("coupang.com"));
            added.countDown();
            await(release);
            return result;
        }));
        await(added);
        // 먼저 더한 쪽이 줄을 잠근 채 커밋하지 않았다. 뒤쪽은 그 잠금이 풀린 뒤 커밋된 값을 읽는다
        CompletableFuture<List<String>> second = CompletableFuture.supplyAsync(() -> transactions.execute(status -> notices.addKeep(userId, List.of("coupang.com"))));
        release.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).containsExactly("coupang.com");
        assertThat(second.get(10, TimeUnit.SECONDS)).isEmpty();
    }


    @Test
    @DisplayName("새로 적은 사이트만 커밋된 뒤 사이트와 종류만 담은 INFO 로그를 한 줄씩 남기고, 이미 적힌 사이트는 남기지 않는다")
    void logsNewSitesOnceWithoutUserValues() {
        try (LogCapture logs = LogCapture.of(SiteNotices.class)) {
            transactions.executeWithoutResult(status -> {
                notices.addKeep(userId, List.of("coupang.com", "naver.com"));
                assertThat(logs.messages(Level.INFO)).isEmpty();
            });
            transactions.executeWithoutResult(status -> notices.addTerms(userId, List.of("coupang.com")));
            // 이미 적힌 사이트와 없는 사용자는 새로 적지 않으므로 줄이 늘지 않는다
            add(List.of("coupang.com"));
            transactions.executeWithoutResult(status -> notices.addTerms(userId, List.of("coupang.com")));
            transactions.executeWithoutResult(status -> notices.addKeep(Long.MAX_VALUE, List.of("kakao.com")));

            // 줄 전체를 비교해 사용자 번호 같은 다른 값이 들어가지 않는 것까지 본다
            assertThat(logs.messages(Level.INFO)).containsExactly(
                "사이트 안내를 기록했다 site=coupang.com kind=keep",
                "사이트 안내를 기록했다 site=naver.com kind=keep",
                "사이트 안내를 기록했다 site=coupang.com kind=terms");
        }
    }


    @Test
    @DisplayName("답 저장이 되돌아가면 기록 로그를 남기지 않고, 다음에 적을 때 한 번 남긴다")
    void doesNotLogRolledBackSites() {
        try (LogCapture logs = LogCapture.of(SiteNotices.class)) {
            transactions.executeWithoutResult(status -> {
                notices.addKeep(userId, List.of("coupang.com"));
                status.setRollbackOnly();
            });
            assertThat(logs.messages(Level.INFO)).isEmpty();

            add(List.of("coupang.com"));
            assertThat(logs.messages(Level.INFO)).containsExactly("사이트 안내를 기록했다 site=coupang.com kind=keep");
        }
    }


    private List<String> add(List<String> sites) {
        return transactions.execute(status -> notices.addKeep(userId, sites));
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
