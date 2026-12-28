package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 둘째 브라우저 구현의 테스트가 프로세스를 남기지 않게 하는 {@link OrphanGuard} 를 본다. Chromium 없이 돈다. */
class OrphanGuardTest {

    @Test
    @DisplayName("JVM 이 쥔 pipe 가 끊기면 적어 둔 프로세스만 끝나고, 빼 둔 프로세스는 그대로다")
    void killsOnlyRegisteredProcesses() throws Exception {
        Process first = sleeping();
        Process dropped = sleeping();
        Process last = sleeping();
        try {
            try (OrphanGuard guard = new OrphanGuard()) {
                guard.add(first);
                guard.add(dropped);
                guard.add(last);
                guard.drop(dropped);
            }

            assertThat(first.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(last.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(dropped.isAlive()).isTrue();
        } finally {
            first.destroyForcibly();
            dropped.destroyForcibly();
            last.destroyForcibly();
        }
    }


    private static Process sleeping() throws IOException {
        return new ProcessBuilder("sleep", "60").start();
    }
}
