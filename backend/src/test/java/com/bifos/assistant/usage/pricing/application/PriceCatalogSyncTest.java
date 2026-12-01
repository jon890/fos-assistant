package com.bifos.assistant.usage.pricing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.pricing.config.PriceCatalogSyncProperties;
import com.bifos.assistant.usage.pricing.config.PricingProperties;
import com.bifos.assistant.usage.pricing.infra.ModelsDevCatalogDownloader;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 가격표 받기 예약 작업이 기존 파일을 언제 바꾸고 언제 그대로 두는지 본다. 받기는 대역이 답하므로 네트워크를 쓰지 않는다.
 */
class PriceCatalogSyncTest {

    private static final Instant NOW = Instant.parse("2026-12-01T05:17:00Z");
    private static final FileTime OLD = FileTime.from(Instant.parse("2026-11-20T04:00:00Z"));
    private static final byte[] FIRST = "{\"openai\":{\"models\":{\"a\":{}}}}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SECOND = "{\"openai\":{\"models\":{\"b\":{}}}}".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;

    private final TestClock clock = new TestClock();
    private final ScriptedDownloader downloader = new ScriptedDownloader();


    @Test
    @DisplayName("첫 기동에 파일이 없으면 받아서 만든다")
    void createsFileOnFirstStartWhenMissing() throws IOException {
        Path file = dir.resolve("catalog.json");
        downloader.answer(FIRST);

        syncOf(file).syncIfDue();

        assertThat(Files.readAllBytes(file)).isEqualTo(FIRST);
        assertThat(leftovers()).isEmpty();
    }


    @Test
    @DisplayName("받은 내용이 지금 파일과 같으면 파일과 수정 시각을 그대로 둔다")
    void keepsFileAndModifiedTimeWhenContentIsSame() throws IOException {
        Path file = existing(FIRST);
        downloader.answer(FIRST);

        syncOf(file).syncIfDue();

        assertThat(Files.getLastModifiedTime(file)).isEqualTo(OLD);
        assertThat(downloader.calls).isEqualTo(1);
    }


    @Test
    @DisplayName("받은 내용이 다르면 새 내용으로 바꾸고 임시 파일을 남기지 않는다")
    void replacesFileWhenContentDiffers() throws IOException {
        Path file = existing(FIRST);
        downloader.answer(SECOND);

        syncOf(file).syncIfDue();

        assertThat(Files.readAllBytes(file)).isEqualTo(SECOND);
        assertThat(Files.getLastModifiedTime(file)).isNotEqualTo(OLD);
        assertThat(leftovers()).isEmpty();
    }


    @Test
    @DisplayName("바꾼 파일은 다른 사용자도 읽을 수 있게 644 로 둔다")
    void replacedFileIsWorldReadable() throws IOException {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Path file = existing(FIRST);
        downloader.answer(SECOND);

        syncOf(file).syncIfDue();

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-r--r--");
    }


    @Test
    @DisplayName("주기 호출은 받기를 백그라운드로 넘기고 스케줄러 스레드를 붙잡지 않는다")
    void scheduledEntryDoesNotBlockSchedulerThread() throws Exception {
        Path file = dir.resolve("catalog.json");
        CountDownLatch release = new CountDownLatch(1);
        downloader.blockUntil(release);
        downloader.answer(FIRST);
        TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
        clock.set(NOW);
        PriceCatalogSync sync = new PriceCatalogSync(
            LiveProperties.fixed(PricingProperties.class, new PricingProperties(file.toString())),
            properties("0 17 * * * *"),
            downloader,
            tasks,
            clock);
        Method scheduled = Arrays.stream(PriceCatalogSync.class.getMethods())
            .filter(method -> method.isAnnotationPresent(Scheduled.class))
            .findFirst()
            .orElseThrow();

        CountDownLatch returned = new CountDownLatch(1);
        Thread scheduler = Thread.ofPlatform().start(() -> {
            try {
                scheduled.invoke(sync);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            } finally {
                returned.countDown();
            }
        });
        try {
            assertThat(returned.await(2, TimeUnit.SECONDS))
                .as("models.dev 가 답하지 않는 동안에도 주기 호출은 곧바로 돌아온다")
                .isTrue();
        } finally {
            release.countDown();
            scheduler.join(Duration.ofSeconds(5));
        }
        tasks.awaitIdle(Duration.ofSeconds(5));
        assertThat(Files.readAllBytes(file)).isEqualTo(FIRST);
    }


    @Test
    @DisplayName("받기나 검사가 실패하면 기존 파일을 그대로 두고 다음 주기에 다시 받는다")
    void keepsFileOnFailureAndRetriesNextTick() throws IOException {
        Path file = existing(FIRST);
        downloader.fail(new IOException("pricing catalog has too few providers: 3 < 100"));
        downloader.answer(SECOND);
        PriceCatalogSync sync = syncOf(file);

        sync.syncIfDue();
        assertThat(Files.readAllBytes(file)).isEqualTo(FIRST);
        assertThat(Files.getLastModifiedTime(file)).isEqualTo(OLD);

        clock.advance(Duration.ofHours(1));
        sync.syncIfDue();
        assertThat(downloader.calls).isEqualTo(2);
        assertThat(Files.readAllBytes(file)).isEqualTo(SECOND);
    }


    @Test
    @DisplayName("첫 기동에 받지 못하면 파일을 만들지 않고 다음 주기에 다시 받는다")
    void retriesWhenFirstStartFails() throws IOException {
        Path file = dir.resolve("catalog.json");
        downloader.fail(new IOException("pricing download timed out"));
        downloader.answer(FIRST);
        PriceCatalogSync sync = syncOf(file);

        sync.syncIfDue();
        assertThat(file).doesNotExist();

        clock.advance(Duration.ofHours(1));
        sync.syncIfDue();
        assertThat(Files.readAllBytes(file)).isEqualTo(FIRST);
    }


    @Test
    @DisplayName("받기에 성공하면 하루가 지나기 전에는 다시 받지 않는다")
    void waitsOneDayAfterSuccess() throws IOException {
        Path file = dir.resolve("catalog.json");
        downloader.answer(FIRST);
        downloader.answer(SECOND);
        PriceCatalogSync sync = syncOf(file);

        sync.syncIfDue();
        clock.advance(PriceCatalogSync.INTERVAL.minusMinutes(1));
        sync.syncIfDue();
        assertThat(downloader.calls).isEqualTo(1);

        clock.advance(Duration.ofMinutes(1));
        sync.syncIfDue();
        assertThat(downloader.calls).isEqualTo(2);
        assertThat(Files.readAllBytes(file)).isEqualTo(SECOND);
    }


    @Test
    @DisplayName("가격표 경로를 비워 두면 받지 않는다")
    void doesNotDownloadWithoutCatalogPath() {
        PriceCatalogSync sync = new PriceCatalogSync(
            LiveProperties.fixed(PricingProperties.class, new PricingProperties("")),
            properties("0 17 * * * *"),
            downloader,
            new TrackingBackgroundTasks(),
            clock);

        sync.syncIfDue();

        assertThat(downloader.calls).isZero();
    }


    @Test
    @DisplayName("주기를 - 로 끄면 기동할 때도 받지 않는다")
    void doesNotDownloadOnStartWhenDisabled() throws InterruptedException {
        TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
        PriceCatalogSync sync = new PriceCatalogSync(
            LiveProperties.fixed(PricingProperties.class, new PricingProperties(dir.resolve("catalog.json").toString())),
            properties("-"),
            downloader,
            tasks,
            clock);

        sync.onReady();
        tasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(downloader.calls).isZero();
    }


    private PriceCatalogSync syncOf(Path file) {
        clock.set(NOW);
        return new PriceCatalogSync(
            LiveProperties.fixed(PricingProperties.class, new PricingProperties(file.toString())),
            properties("0 17 * * * *"),
            downloader,
            new TrackingBackgroundTasks(),
            clock);
    }


    private static PriceCatalogSyncProperties properties(String cron) {
        return new PriceCatalogSyncProperties(cron, "https://pricing.invalid/api.json");
    }


    private Path existing(byte[] body) throws IOException {
        Path file = dir.resolve("catalog.json");
        Files.write(file, body);
        Files.setLastModifiedTime(file, OLD);
        return file;
    }


    private List<Path> leftovers() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(each -> each.getFileName().toString().endsWith(".tmp")).toList();
        }
    }


    /** 차례로 정한 답을 내는 대역이다. 답을 다 쓰면 받기 실패로 답한다. */
    private static final class ScriptedDownloader extends ModelsDevCatalogDownloader {

        private final Deque<Object> answers = new ArrayDeque<>();
        private volatile CountDownLatch gate = new CountDownLatch(0);
        private volatile int calls;


        void blockUntil(CountDownLatch release) {
            gate = release;
        }


        void answer(byte[] body) {
            answers.add(body);
        }


        void fail(IOException failure) {
            answers.add(failure);
        }


        @Override
        public byte[] download(URI source) throws IOException, InterruptedException {
            calls++;
            gate.await();
            Object next = answers.poll();
            if (next instanceof byte[] body) {
                return body;
            }
            throw next instanceof IOException failure ? failure : new IOException("no scripted answer");
        }
    }
}
