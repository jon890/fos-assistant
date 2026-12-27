package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.application.SiteNotices;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.SiteNoticeRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 사이트 안내와 구매 단계를 여러 요청이 함께 적을 때 실제 MySQL 의 잠금과 기본 키로 한 줄만 남는지 본다. 값은 합성이다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class UserSiteListsMysqlTest {

    @Autowired
    SiteNotices notices;
    @Autowired
    PurchaseReach reach;
    @Autowired
    SiteNoticeRepository repository;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transactions;

    private Long userId;


    @BeforeEach
    void setUp() {
        userId = users.save(AppUser.of("site-lists-" + UUID.randomUUID() + "@example.com", "site-lists", 1L, UserRole.MEMBER)).id();
    }


    @AfterEach
    void tearDown() {
        users.deleteById(userId);
    }


    @RepeatedTest(5)
    @DisplayName("여러 답이 같은 사이트들을 서로 다른 순서로 동시에 더해도 모두 오류 없이 끝나고, 사이트마다 한 줄만 남으며 한 답만 더한 사이트로 받는다")
    void keepsOneNoticePerSite() throws Exception {
        List<String> sites = List.of("coupang.com", "kakao.com", "naver.com");

        List<List<String>> added = together(8, index -> notices.addKeep(userId, index % 2 == 0 ? sites : sites.reversed()));

        assertThat(added.stream().flatMap(List::stream)).containsExactlyInAnyOrderElementsOf(sites);
        assertThat(jdbc.queryForList("select site from user_site_notice where user_id = ?", String.class, userId))
            .containsExactlyInAnyOrderElementsOf(sites);
    }


    @RepeatedTest(5)
    @DisplayName("여러 답이 유지 안내와 약관 안내를 서로 다른 사이트 순서로 함께 적어도 모두 오류 없이 끝나고 안내마다 한 줄만 남는다")
    void keepsOneNoticePerKindAndSite() throws Exception {
        List<String> sites = List.of("coupang.com", "kakao.com", "naver.com");

        List<Integer> added = together(8, index -> {
            List<String> ordered = index % 2 == 0 ? sites : sites.reversed();
            return notices.addKeep(userId, ordered).size() + notices.addTerms(userId, ordered).size();
        });

        assertThat(added.stream().mapToInt(Integer::intValue).sum()).isEqualTo(6);
        assertThat(jdbc.queryForObject("select count(*) from user_site_notice where user_id = ?", Integer.class, userId)).isEqualTo(6);
    }


    @Test
    @DisplayName("먼저 적은 답이 커밋하지 않은 사이에 온 답은 기다렸다가, 앞 답이 커밋되면 빈 목록을 받고 되돌아가면 자기가 더한 사이트로 받는다")
    void waitsForFirstAnswer() throws Exception {
        assertThat(secondAnswer("coupang.com", false)).isEmpty();
        assertThat(secondAnswer("kakao.com", true)).containsExactly("kakao.com");

        assertThat(jdbc.queryForList("select site from user_site_notice where user_id = ?", String.class, userId))
            .containsExactlyInAnyOrder("coupang.com", "kakao.com");
    }


    @Test
    @DisplayName("같은 사이트를 겹쳐 넣으면 줄을 더하지 않고, 그 트랜잭션은 이어서 다른 사이트를 적어 커밋한다")
    void continuesAfterDuplicate() {
        transactions.executeWithoutResult(status -> {
            assertThat(repository.addIfAbsent(userId, SiteNoticeKind.KEEP, "coupang.com")).isEqualTo(1);
            assertThat(repository.addIfAbsent(userId, SiteNoticeKind.KEEP, "coupang.com")).isZero();
            assertThat(repository.addIfAbsent(userId, SiteNoticeKind.KEEP, "naver.com")).isEqualTo(1);
        });

        assertThat(jdbc.queryForList("select site from user_site_notice where user_id = ?", String.class, userId))
            .containsExactlyInAnyOrder("coupang.com", "naver.com");
    }


    @RepeatedTest(5)
    @DisplayName("여러 구매가 같은 사이트의 다른 단계를 동시에 적어도 모두 오류 없이 끝나고 가장 뒤 단계 한 줄만 남는다")
    void keepsFarthestStage() throws Exception {
        PurchaseStage[] stages = PurchaseStage.values();

        together(stages.length * 2, index -> {
            reach.reach(userId, "example.com", stages[index % stages.length]);
            return index;
        });

        assertThat(jdbc.queryForList("select stage from user_purchase_reach where user_id = ?", String.class, userId)).containsExactly("PAID");
    }


    @Test
    @DisplayName("뒤 단계로 올릴 때만 시각이 함께 바뀌고, 앞 단계나 같은 단계가 늦게 오면 단계와 시각이 그대로다")
    void movesStageAndTimeTogether() {
        Instant old = Instant.parse("2026-01-01T00:00:00Z");
        reach(PurchaseStage.ITEM);
        jdbc.update("update user_purchase_reach set reached_at = ? where user_id = ?", Timestamp.from(old), userId);

        reach(PurchaseStage.LOGIN);
        reach(PurchaseStage.ITEM);
        assertThat(stage()).isEqualTo("ITEM");
        assertThat(reachedAt()).isEqualTo(old);

        reach(PurchaseStage.PAY_CARD);
        assertThat(stage()).isEqualTo("PAY_CARD");
        assertThat(reachedAt()).isAfter(old);
    }


    @Test
    @DisplayName("사용자를 지우면 사이트 안내와 구매 단계가 함께 지워지고, 지운 사용자에게는 오류 없이 아무것도 적지 않는다")
    void deletesWithUser() {
        transactions.executeWithoutResult(status -> notices.addTerms(userId, List.of("coupang.com")));
        reach(PurchaseStage.ITEM);

        users.deleteById(userId);
        List<String> added = transactions.execute(status -> notices.addKeep(userId, List.of("coupang.com")));
        reach(PurchaseStage.PAID);

        assertThat(added).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from user_site_notice where user_id = ?", Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from user_purchase_reach where user_id = ?", Integer.class, userId)).isZero();
    }


    /** 앞 답이 줄을 넣고 커밋하지 않은 채 뒤 답을 시작해, 뒤 답이 받은 사이트를 준다. */
    private List<String> secondAnswer(String site, boolean firstRollsBack) throws Exception {
        CountDownLatch added = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> first = pool.submit(() -> transactions.executeWithoutResult(status -> {
                assertThat(notices.addKeep(userId, List.of(site))).containsExactly(site);
                added.countDown();
                await(release);
                if (firstRollsBack) {
                    status.setRollbackOnly();
                }
            }));
            await(added);
            Future<List<String>> second = pool.submit(() -> transactions.execute(status -> notices.addKeep(userId, List.of(site))));
            // 앞 답이 끝나기 전에는 새 사이트인지 정해지지 않으므로 끝나지 않아야 한다
            Thread.sleep(300);
            assertThat(second.isDone()).isFalse();
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
            return second.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
    }


    /** 모두 준비된 뒤 한꺼번에 시작하고, 하나라도 오류로 끝나면 던진다. */
    private <T> List<T> together(int count, Work<T> work) throws Exception {
        CyclicBarrier start = new CyclicBarrier(count);
        List<Future<T>> running = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<T> one = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return transactions.execute(status -> work.run(index));
                };
                running.add(pool.submit(one));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> one : running) {
                results.add(one.get(20, TimeUnit.SECONDS));
            }
            return results;
        }
    }


    private void reach(PurchaseStage stage) {
        transactions.executeWithoutResult(status -> reach.reach(userId, "example.com", stage));
    }


    private String stage() {
        return jdbc.queryForObject("select stage from user_purchase_reach where user_id = ?", String.class, userId);
    }


    private Instant reachedAt() {
        return jdbc.queryForObject("select reached_at from user_purchase_reach where user_id = ?", Timestamp.class, userId).toInstant();
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    @FunctionalInterface
    private interface Work<T> {
        T run(int index);
    }
}
