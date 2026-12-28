package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** MySQL 의 트랜잭션은 처음 읽은 때의 DB 를 끝까지 본다. 그 트랜잭션이 커밋 뒤에 읽은 옛 값이 메모리에 남지 않는지 본다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class InstallationSettingCacheMysqlTest {

    @Autowired
    InstallationSettingStore settings;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("저장이 커밋되기 전의 DB 를 보는 긴 트랜잭션이 옛 값을 읽어도 다음 요청은 새 값을 읽는다")
    void oldSnapshotDoesNotStayInMemory() {
        settings.write("TEST.a", "old");

        transactions.executeWithoutResult(status -> {
            // 다른 설정을 DB 에서 읽어 이 트랜잭션이 보는 때를 정한다
            assertThat(settings.read("TEST.b")).isEmpty();
            CompletableFuture.runAsync(() -> settings.write("TEST.a", "new")).join();
            assertThat(settings.read("TEST.a")).contains("old");
        });

        assertThat(settings.read("TEST.a")).contains("new");
    }
}
