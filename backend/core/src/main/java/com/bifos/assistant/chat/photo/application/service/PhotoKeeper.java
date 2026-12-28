package com.bifos.assistant.chat.photo.application.service;

import com.bifos.assistant.chat.artifact.application.LinkImageService;
import com.bifos.assistant.chat.attachment.application.dto.InspectedImage;
import com.bifos.assistant.chat.photo.application.dto.KeptPhoto;
import com.bifos.assistant.chat.photo.config.AnswerPhotoProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 바깥 사진을 받아 메모리에 잠시 둔다. 누가 어떤 주소를 받아도 되는지는 부르는 쪽이 먼저 확인한다.
 *
 * <p>받기는 비서가 찾은 사진 받기와 같은 검사({@link LinkImageService#readDirect})를 쓴다. https 와 공개 웹 주소만 열고, 머리 바이트가 그림
 * 형식인지 본다. 여기서는 한 장 상한, 보관 기간, 전체 상한, 받지 못한 주소의 기억만 더한다. 사이트별 규칙과 사진 고르기는 두지 않는다.
 *
 * <p>디스크와 데이터베이스에 남기지 않는다. 재시작하면 비고, 보이는 기간 안의 다음 요청이 다시 받는다.
 *
 * <p>링크 사진 받기의 실행기는 동시 4개를 넘으면 바로 거절한다. 결과 카드는 항목마다 사진을 함께 부르므로 여기서 동시 {@value #MAX_FETCHES}개로 줄여 차례를
 * 기다리게 한다. 같은 주소를 동시에 부르면 한 번만 받고 나머지는 그 결과를 기다린다.
 *
 * <p>실패는 주소의 잘못(공개 웹 주소가 아님, 그림이 아님, 크기 상한)일 때만 기억한다. 연결 실패, 시간 초과, 차례를 받지 못함, 200 이 아닌 답은
 * 링크 사진 받기가 한 까닭으로 묶어 내므로 모두 기억하지 않고 다음 요청이 다시 받는다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PhotoKeeper {
    /** 동시에 바깥에서 받는 사진 수다. 링크 사진 받기 실행기(동시 4개)를 다른 기능과 나눠 쓰므로 그 절반을 넘지 않는다. */
    static final int MAX_FETCHES = 2;
    /** 차례를 기다리는 상한이다. 링크 사진 받기 한 번의 전체 시간(기본 10초)보다 넉넉히 둔다. */
    private static final long WAIT_SECONDS = 20;
    /** 다시 받아도 같은 결과라 기억하는 실패 까닭이다. */
    private static final Set<ErrorCode> LASTING = Set.of(
        ErrorCode.IMAGE_SOURCE_LINK_BLOCKED,
        ErrorCode.IMAGE_SOURCE_LINK_NO_IMAGE,
        ErrorCode.IMAGE_SOURCE_LINK_TOO_LARGE);

    private final LinkImageService images;
    private final AnswerPhotoProperties properties;
    private final Clock clock;

    /** 쓴 순서로 둔다. 전체 상한을 넘으면 가장 오래 쓰지 않은 사진부터 지운다. */
    private final LinkedHashMap<String, Kept> kept = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, Instant> failures = new HashMap<>();
    private final Semaphore fetches = new Semaphore(MAX_FETCHES, true);
    /** 지금 받는 중인 주소다. 같은 주소의 다음 요청은 새로 받지 않고 이 결과를 기다린다. */
    private final Map<String, CompletableFuture<KeptPhoto>> inflight = new HashMap<>();
    private long keptBytes;


    /**
     * @param link https 주소
     * @throws ApiException {@link ErrorCode#ANSWER_PHOTO_UNAVAILABLE} 는 받지 못했을 때다
     */
    public KeptPhoto read(URI link) {
        String key = link.toASCIIString();
        CompletableFuture<KeptPhoto> mine = null;
        CompletableFuture<KeptPhoto> running;
        synchronized (this) {
            clean(clock.instant());
            Kept hit = kept.get(key);
            if (hit != null) {
                return hit.photo();
            }
            if (failures.containsKey(key)) {
                throw unavailable(null);
            }
            running = inflight.get(key);
            if (running == null) {
                mine = new CompletableFuture<>();
                inflight.put(key, mine);
            }
        }
        if (mine == null) {
            return await(running);
        }
        try {
            KeptPhoto photo = fetchInTurn(link);
            synchronized (this) {
                keep(key, photo, clock.instant());
            }
            mine.complete(photo);
            return photo;
        } catch (ApiException ex) {
            if (LASTING.contains(ex.code())) {
                synchronized (this) {
                    failures.put(key, clock.instant());
                }
            }
            ApiException rejected = ex.code() == ErrorCode.ANSWER_PHOTO_UNAVAILABLE ? ex : unavailable(ex);
            mine.completeExceptionally(rejected);
            throw rejected;
        } finally {
            // Error 처럼 위에서 잡지 않은 것으로 끝나도 같은 주소를 기다리는 요청을 깨운다. 이미 끝났으면 아무것도 바꾸지 않는다.
            mine.completeExceptionally(unavailable(null));
            synchronized (this) {
                inflight.remove(key);
            }
        }
    }


    /** 기간이 지난 사진과 받지 못한 기억을 지운다. */
    @Scheduled(cron = "${assistant.chat.answer-photo.cleanup-cron:0 */10 * * * *}")
    public void runScheduled() {
        int removed = clean(clock.instant());
        if (removed > 0) {
            log.info("기간이 지난 답 사진을 지웠다 count={}", removed);
        }
    }


    /**
     * {@code now} 에 기간이 지난 사진과 받지 못한 기억을 지운다.
     *
     * @return 지운 사진 수
     */
    public synchronized int clean(Instant now) {
        int removed = 0;
        Iterator<Kept> photos = kept.values().iterator();
        while (photos.hasNext()) {
            Kept photo = photos.next();
            if (!photo.keptAt().plus(properties.keepFor()).isAfter(now)) {
                photos.remove();
                keptBytes -= photo.photo().bytes().length;
                removed++;
            }
        }
        failures.values().removeIf(at -> !at.plus(properties.failureFor()).isAfter(now));
        return removed;
    }


    /** 메모리에 둔 사진의 바이트 합이다. */
    public synchronized long keptBytes() {
        return keptBytes;
    }


    /** 받기 차례를 기다려 받는다. 차례를 받지 못하면 {@link ErrorCode#ANSWER_PHOTO_UNAVAILABLE} 이고 실패로 기억하지 않는다. */
    private KeptPhoto fetchInTurn(URI link) {
        try {
            if (!fetches.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("답 사진 받기 차례를 받지 못했다 host={}", link.getHost());
                throw unavailable(null);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable(ex);
        }
        try {
            InspectedImage image = images.readDirect(link);
            if (image.bytes().length > properties.maxPhotoBytes()) {
                log.warn("답 사진이 한 장 상한을 넘는다 host={} bytes={}", link.getHost(), image.bytes().length);
                throw new ApiException(ErrorCode.IMAGE_SOURCE_LINK_TOO_LARGE, "answer photo is too large");
            }
            return new KeptPhoto(image.contentType(), image.bytes());
        } finally {
            fetches.release();
        }
    }


    /** 같은 주소를 먼저 받는 요청의 결과를 기다린다. */
    private static KeptPhoto await(CompletableFuture<KeptPhoto> running) {
        try {
            return running.join();
        } catch (CompletionException ex) {
            if (ex.getCause() instanceof ApiException api) {
                throw api;
            }
            throw unavailable(ex.getCause());
        }
    }


    private void keep(String key, KeptPhoto photo, Instant now) {
        Kept previous = kept.remove(key);
        if (previous != null) {
            keptBytes -= previous.photo().bytes().length;
        }
        kept.put(key, new Kept(photo, now));
        keptBytes += photo.bytes().length;
        Iterator<Kept> oldest = kept.values().iterator();
        while (keptBytes > properties.maxKeptBytes() && oldest.hasNext()) {
            Kept evicted = oldest.next();
            oldest.remove();
            keptBytes -= evicted.photo().bytes().length;
        }
    }


    private static ApiException unavailable(Throwable cause) {
        return cause == null
            ? new ApiException(ErrorCode.ANSWER_PHOTO_UNAVAILABLE, "answer photo is not usable")
            : new ApiException(ErrorCode.ANSWER_PHOTO_UNAVAILABLE, "answer photo is not usable", cause);
    }


    private record Kept(KeptPhoto photo, Instant keptAt) {
    }
}
