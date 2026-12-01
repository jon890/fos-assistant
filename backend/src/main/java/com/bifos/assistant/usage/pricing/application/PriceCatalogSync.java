package com.bifos.assistant.usage.pricing.application;

import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.pricing.config.PriceCatalogSyncProperties;
import com.bifos.assistant.usage.pricing.config.PricingProperties;
import com.bifos.assistant.usage.pricing.infra.ModelsDevCatalogDownloader;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * models.dev 가격표를 하루 한 번 받아 {@code assistant.pricing.catalog-path} 의 파일을 바꾼다(ADR-20261201 / pricing-sync).
 *
 * <p>기동하면 곧바로 한 번 받고, 그 뒤로는 주기마다 받을 때가 됐는지 본다. 지난 받기가 성공한 지 {@link #INTERVAL} 이 지났거나
 * 지난 받기가 실패했으면 받는다. 그래서 첫 기동에 받지 못해도 다음 주기에 다시 받는다.
 *
 * <p>받기나 검사가 실패하면 기존 파일을 그대로 둔다. 받은 내용이 지금 파일과 같으면 파일을 다시 쓰지 않는다. 파일의 수정 시각이
 * {@code pricing_version} 이 되므로, 같은 가격이 다른 버전으로 적히지 않게 하려는 것이다(ADR-004). 바꿀 때는 같은 디렉터리에
 * 임시 파일로 쓴 뒤 이름을 바꿔, {@code ModelsDevPriceCatalog} 가 반쯤 쓴 파일을 읽지 않게 한다. 새 파일은 그쪽이 수정 시각을 보고
 * 다시 읽는다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PriceCatalogSync {

    /** 받기에 성공한 뒤 다음에 받기까지의 간격이다. */
    static final Duration INTERVAL = Duration.ofDays(1);

    private final LiveProperties<PricingProperties> pricing;
    private final PriceCatalogSyncProperties properties;
    private final ModelsDevCatalogDownloader downloader;
    private final BackgroundTasks backgroundTasks;
    private final Clock clock;
    private final ReentrantLock running = new ReentrantLock();

    /** 마지막으로 받기에 성공한 시각이다. 메모리에만 두므로 다시 기동하면 곧바로 다시 받는다. */
    private volatile Instant lastSuccessAt;


    /** 기동을 늦추지 않게 백그라운드에서 받는다. 검사에서는 설정으로 끄고 {@link #syncIfDue} 를 직접 부른다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (properties.enabled()) {
            syncInBackground();
        }
    }


    /**
     * 받기를 백그라운드로 넘기고 곧바로 돌아온다.
     *
     * <p>일정 실행의 스레드는 하나라, 여기서 models.dev 를 기다리면 그동안 예약 작업 발화 같은 다른 일정이 멈춘다.
     */
    @Scheduled(cron = "${assistant.pricing.sync.cron}")
    public void syncInBackground() {
        backgroundTasks.start("price-catalog-sync", this::syncIfDue);
    }


    /** 받을 때가 됐으면 받는다. 이미 받고 있으면 기다리지 않고 넘어간다. */
    void syncIfDue() {
        if (!running.tryLock()) {
            return;
        }
        try {
            Instant last = lastSuccessAt;
            if (last != null && clock.instant().isBefore(last.plus(INTERVAL))) {
                return;
            }
            sync();
        } finally {
            running.unlock();
        }
    }


    private void sync() {
        String catalogPath = pricing.current().catalogPath();
        if (catalogPath == null || catalogPath.isBlank()) {
            log.debug("가격 카탈로그 경로를 설정하지 않아 가격표를 받지 않는다");
            return;
        }
        Path target = Path.of(catalogPath);
        try {
            byte[] body = downloader.download(URI.create(properties.sourceUrl()));
            if (replaceIfChanged(target, body)) {
                log.info("가격표를 새로 받아 바꿨다 bytes={}", body.length);
            } else {
                log.info("받은 가격표가 지금 것과 같아 그대로 둔다");
            }
            lastSuccessAt = clock.instant();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("가격표를 받다가 멈췄다. 지금 가격표를 계속 쓴다");
        } catch (IOException | RuntimeException ex) {
            log.warn("가격표를 받지 못했다. 지금 가격표를 계속 쓰고 다음 주기에 다시 받는다", ex);
        }
    }


    /**
     * 내용이 다를 때만 파일을 바꾼다.
     *
     * @return 파일을 바꿨는가
     */
    private static boolean replaceIfChanged(Path target, byte[] body) throws IOException {
        if (Files.isRegularFile(target) && Arrays.equals(Files.readAllBytes(target), body)) {
            return false;
        }
        Path directory = target.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "." + target.getFileName() + ".", ".tmp");
        try {
            Files.write(temporary, body);
            readableByAll(temporary);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return true;
    }


    /**
     * 임시 파일은 소유자만 읽게 만들어진다. 옮기기 전의 홈서버 스크립트가 쓰던 644 로 맞춰, 운영에서 같은 파일을 읽는 다른 사용자도
     * 읽게 한다. POSIX 권한이 없는 파일 시스템은 그대로 둔다.
     */
    private static void readableByAll(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException ignored) {
            // POSIX 권한이 없는 파일 시스템이다.
        }
    }
}
