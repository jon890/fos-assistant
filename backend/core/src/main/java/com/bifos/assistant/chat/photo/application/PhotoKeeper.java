package com.bifos.assistant.chat.photo.application;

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
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class PhotoKeeper {
    private final LinkImageService images;
    private final AnswerPhotoProperties properties;
    private final Clock clock;

    /** 쓴 순서로 둔다. 전체 상한을 넘으면 가장 오래 쓰지 않은 사진부터 지운다. */
    private final LinkedHashMap<String, Kept> kept = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, Instant> failures = new HashMap<>();
    private long keptBytes;


    /**
     * @param link https 주소
     * @throws ApiException {@link ErrorCode#ANSWER_PHOTO_UNAVAILABLE} 는 받지 못했을 때다
     */
    public KeptPhoto read(URI link) {
        String key = link.toASCIIString();
        synchronized (this) {
            clean(clock.instant());
            Kept hit = kept.get(key);
            if (hit != null) {
                return hit.photo();
            }
            if (failures.containsKey(key)) {
                throw unavailable(null);
            }
        }
        KeptPhoto photo;
        try {
            photo = fetch(link);
        } catch (ApiException ex) {
            synchronized (this) {
                failures.put(key, clock.instant());
            }
            throw ex.code() == ErrorCode.ANSWER_PHOTO_UNAVAILABLE ? ex : unavailable(ex);
        }
        synchronized (this) {
            keep(key, photo, clock.instant());
        }
        return photo;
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


    private KeptPhoto fetch(URI link) {
        InspectedImage image = images.readDirect(link);
        if (image.bytes().length > properties.maxPhotoBytes()) {
            log.warn("답 사진이 한 장 상한을 넘는다 host={} bytes={}", link.getHost(), image.bytes().length);
            throw unavailable(null);
        }
        return new KeptPhoto(image.contentType(), image.bytes());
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
