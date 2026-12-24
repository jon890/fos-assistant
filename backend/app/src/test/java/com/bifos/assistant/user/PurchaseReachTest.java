package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.PurchaseReachRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 구매가 사이트마다 이른 단계를 사용자 줄에 적는 것을 실제 DB 로 본다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 값은 합성이다. */
@BackendIntegrationTest
class PurchaseReachTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired
    PurchaseReach reach;
    @Autowired
    PurchaseReachRepository repository;
    @Autowired
    AppUserRepository users;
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
        users.deleteById(userId);
    }


    @Test
    @DisplayName("뒤 단계로만 올라가고, 앞 단계나 같은 단계가 늦게 오면 단계와 시각을 그대로 둔다")
    void onlyMovesForward() {
        reach(userId, "example.com", PurchaseStage.LOGIN);
        reach(userId, "example.com", PurchaseStage.ORDER_SHEET);
        String before = stored();

        reach(userId, "example.com", PurchaseStage.ITEM);
        reach(userId, "example.com", PurchaseStage.ORDER_SHEET);

        assertThat(stored()).isEqualTo(before);
        assertThat(JSON.readTree(before).path("example.com").path("stage").asString()).isEqualTo("ORDER_SHEET");
    }


    @Test
    @DisplayName("사이트마다 따로 적고 단계와 시각 말고는 아무 값도 남기지 않는다")
    void keepsStageAndTimeOnly() {
        reach(userId, "example.com", PurchaseStage.PAID);
        reach(userId, "example.org", PurchaseStage.ITEM);

        JsonNode root = JSON.readTree(stored());
        assertThat(root.propertyNames()).containsExactlyInAnyOrder("example.com", "example.org");
        assertThat(root.path("example.com").propertyNames()).containsExactlyInAnyOrder("stage", "at");
        assertThat(root.path("example.org").path("stage").asString()).isEqualTo("ITEM");
    }


    @Test
    @DisplayName("칸의 글이 깨졌거나 모르는 단계가 있으면 예외 없이 쓰지 않고, 없는 사용자도 예외 없이 지나간다")
    void leavesUnreadableValue() {
        for (String broken : new String[] {"{", "[]", "{\"example.com\":{\"stage\":\"LATER\"}}"}) {
            transactions.executeWithoutResult(status -> repository.store(userId, broken));
            reach(userId, "example.com", PurchaseStage.PAID);
            assertThat(stored()).isEqualTo(broken);
        }
        reach(Long.MAX_VALUE, "example.com", PurchaseStage.PAID);
    }


    private void reach(Long id, String site, PurchaseStage stage) {
        transactions.executeWithoutResult(status -> reach.reach(id, site, stage));
    }


    private String stored() {
        return transactions.execute(status -> repository.lockAndReadJson(userId).getFirst());
    }
}
