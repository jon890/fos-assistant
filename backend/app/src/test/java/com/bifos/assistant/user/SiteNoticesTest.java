package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LogCapture;
import com.bifos.assistant.user.application.SiteNotices;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 사이트마다 한 번 보인 안내를 적는 것을 본다. 동시 저장은 {@link UserSiteListsMysqlTest} 가 실제 MySQL 로 본다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 값은 합성이다. */
@BackendIntegrationTest
class SiteNoticesTest {

    @Autowired
    SiteNotices notices;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;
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
        // H2 의 표는 엔티티에서 만들어 외래 키가 없다
        jdbc.update("delete from user_site_notice where user_id = ?", userId);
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
    @DisplayName("약관 안내를 적어도 유지 안내는 그대로 두고, 같은 사이트의 약관 안내를 다시 더하면 빈 목록이다")
    void addsTermsBesideKeep() {
        assertThat(add(List.of("coupang.com"))).containsExactly("coupang.com");

        assertThat(addTerms(List.of("coupang.com"))).containsExactly("coupang.com");
        assertThat(addTerms(List.of("coupang.com"))).isEmpty();

        assertThat(stored()).containsExactly("KEEP:coupang.com", "TERMS:coupang.com");
    }


    @Test
    @DisplayName("한 번에 같은 사이트를 두 번 받아도 한 줄만 적고, 돌려주는 순서는 받은 순서다")
    void keepsGivenOrderWithoutRepeats() {
        assertThat(add(List.of("naver.com", "coupang.com", "naver.com"))).containsExactly("naver.com", "coupang.com");

        assertThat(stored()).containsExactlyInAnyOrder("KEEP:coupang.com", "KEEP:naver.com");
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


    private List<String> addTerms(List<String> sites) {
        return transactions.execute(status -> notices.addTerms(userId, sites));
    }


    private List<String> stored() {
        return jdbc.queryForList("select concat(kind, ':', site) from user_site_notice where user_id = ? order by kind, site", String.class, userId);
    }
}
