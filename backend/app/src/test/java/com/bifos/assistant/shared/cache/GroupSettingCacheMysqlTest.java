package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.user.application.GroupSettingStore;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** MySQL 의 트랜잭션은 처음 읽은 때의 DB 를 끝까지 본다. 그 트랜잭션이 커밋 뒤에 읽은 옛 값이 메모리에 남지 않는지 본다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class GroupSettingCacheMysqlTest {

    /** 다른 테스트가 쓰지 않는 그룹 번호다. */
    private static final long GROUP = 8_402_000_001L;

    @Autowired
    GroupSettingStore settings;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("저장이 커밋되기 전의 DB 를 보는 긴 트랜잭션이 옛 값을 읽어도 다음 요청은 새 값을 읽는다")
    void oldSnapshotDoesNotStayInMemory() {
        settings.write(GROUP, "TEST.a", "old");

        transactions.executeWithoutResult(status -> {
            settings.groupsWithPrefix("TEST.");
            CompletableFuture.runAsync(() -> settings.write(GROUP, "TEST.a", "new")).join();
            assertThat(settings.read(GROUP, "TEST.a")).contains("old");
        });

        assertThat(settings.read(GROUP, "TEST.a")).contains("new");
    }
}
