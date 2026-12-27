package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 구매가 사이트마다 이른 단계를 적는 것을 본다. 동시 저장은 {@link UserSiteListsMysqlTest} 가 실제 MySQL 로 본다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 값은 합성이다. */
@BackendIntegrationTest
class PurchaseReachTest {

    private static final Instant OLD = Instant.parse("2026-01-01T00:00:00Z");
    @Autowired
    PurchaseReach reach;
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
        userId = users.save(AppUser.of("purchase-reach-" + UUID.randomUUID() + "@example.com", "purchase-reach", 1L, UserRole.MEMBER)).id();
    }


    @AfterEach
    void tearDown() {
        // H2 의 표는 엔티티에서 만들어 외래 키가 없다
        jdbc.update("delete from user_purchase_reach where user_id = ?", userId);
        users.deleteById(userId);
    }


    @Test
    @DisplayName("뒤 단계로만 올라가며 시각도 함께 바뀌고, 앞 단계나 같은 단계가 늦게 오면 단계와 시각을 그대로 둔다")
    void onlyMovesForward() {
        reach(userId, "example.com", PurchaseStage.LOGIN);
        jdbc.update("update user_purchase_reach set reached_at = ? where user_id = ?", Timestamp.from(OLD), userId);
        reach(userId, "example.com", PurchaseStage.LOGIN);
        assertThat(stored()).containsExactly("example.com:LOGIN");
        assertThat(reachedAt()).isEqualTo(OLD);

        reach(userId, "example.com", PurchaseStage.ORDER_SHEET);
        assertThat(stored()).containsExactly("example.com:ORDER_SHEET");
        assertThat(reachedAt()).isAfter(OLD);

        jdbc.update("update user_purchase_reach set reached_at = ? where user_id = ?", Timestamp.from(OLD), userId);
        reach(userId, "example.com", PurchaseStage.ITEM);
        reach(userId, "example.com", PurchaseStage.ORDER_SHEET);
        assertThat(stored()).containsExactly("example.com:ORDER_SHEET");
        assertThat(reachedAt()).isEqualTo(OLD);
    }


    @Test
    @DisplayName("사이트마다 따로 적고, 없는 사용자는 예외 없이 적지 않는다")
    void keepsOneRowPerSite() {
        reach(userId, "example.com", PurchaseStage.PAID);
        reach(userId, "example.org", PurchaseStage.ITEM);
        reach(Long.MAX_VALUE, "example.com", PurchaseStage.PAID);

        assertThat(stored()).containsExactly("example.com:PAID", "example.org:ITEM");
        assertThat(jdbc.queryForObject("select count(*) from user_purchase_reach where user_id = ?", Long.class, Long.MAX_VALUE)).isZero();
    }


    @Test
    @DisplayName("읽을 때는 그 사용자가 사이트마다 가장 멀리 간 단계만 주고, 같은 그룹의 다른 사용자가 간 단계는 섞지 않는다")
    void readsOnlyOwnFarthestStage() {
        Long otherId = users.save(AppUser.of("purchase-reach-" + UUID.randomUUID() + "@example.com", "purchase-reach", 1L, UserRole.MEMBER)).id();
        try {
            reach(userId, "example.com", PurchaseStage.ITEM);
            reach(userId, "example.com", PurchaseStage.ORDER_SHEET);
            reach(userId, "example.com", PurchaseStage.LOGIN);
            reach(userId, "example.org", PurchaseStage.LOGIN);
            reach(otherId, "example.com", PurchaseStage.PAID);
            reach(otherId, "example.net", PurchaseStage.PAID);

            assertThat(reach.farthest(userId)).isEqualTo(Map.of("example.com", PurchaseStage.ORDER_SHEET, "example.org", PurchaseStage.LOGIN));
        } finally {
            jdbc.update("delete from user_purchase_reach where user_id = ?", otherId);
            users.deleteById(otherId);
        }
    }


    private void reach(Long id, String site, PurchaseStage stage) {
        transactions.executeWithoutResult(status -> reach.reach(id, site, stage));
    }


    private List<String> stored() {
        return jdbc.queryForList("select concat(site, ':', stage) from user_purchase_reach where user_id = ? order by site", String.class, userId);
    }


    private Instant reachedAt() {
        return jdbc.queryForObject("select reached_at from user_purchase_reach where user_id = ?", Timestamp.class, userId).toInstant();
    }
}
