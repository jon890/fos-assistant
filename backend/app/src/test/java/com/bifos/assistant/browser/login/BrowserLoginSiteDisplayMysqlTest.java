package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@BackendIntegrationTest
@MysqlIntegrationTest
class BrowserLoginSiteDisplayMysqlTest {

    @Autowired
    BrowserLoginSiteDisplayRepository displays;
    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("같은 사이트를 함께 확인하면 더 나중에 시작한 이름과 각각 확인한 그림을 보존한다")
    void keepsLatestSuccessfulValuesIndependently() throws Exception {
        String site = UUID.randomUUID() + ".example.com";
        String firstHost = "a." + site;
        String secondHost = "b." + site;
        Instant older = Instant.parse("2026-12-01T00:00:00Z");
        Instant newer = older.plusSeconds(1);
        byte[] png = {1, 2, 3};
        CountDownLatch start = new CountDownLatch(1);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var early = pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                transactions.executeWithoutResult(status -> {
                    displays.rememberName(site, firstHost, "앞서 읽은 이름", older);
                    displays.rememberIcon(site, firstHost, png, older);
                });
                return null;
            });
            var late = pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                transactions.executeWithoutResult(status -> displays.rememberName(site, secondHost, "나중에 읽은 이름", newer));
                return null;
            });
            start.countDown();
            early.get(10, TimeUnit.SECONDS);
            late.get(10, TimeUnit.SECONDS);
        }
        transactions.executeWithoutResult(status -> displays.rememberName(site, firstHost, "늦게 도착한 이전 결과", older));

        var row = displays.findById(site).orElseThrow();
        assertThat(row.displayName()).isEqualTo("나중에 읽은 이름");
        assertThat(row.nameHost()).isEqualTo(secondHost);
        assertThat(row.nameReadAt()).isEqualTo(newer);
        assertThat(row.iconPng()).containsExactly(png);
        assertThat(row.iconHost()).isEqualTo(firstHost);
        assertThat(row.iconReadAt()).isEqualTo(older);
        assertThat(displays.findName(site, firstHost)).isEmpty();
        assertThat(displays.findName(site, secondHost)).contains("나중에 읽은 이름");
    }
}
