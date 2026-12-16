package com.bifos.assistant.chat.photo.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 비서 답의 결과 항목 사진을 받아 잠시 보관하는 제한이다(docs/features/chat/result-photo/spec.md).
 *
 * <p>사진은 메모리에만 둔다. 디스크와 데이터베이스에 남기지 않는다.
 *
 * @param showFor 답을 저장한 뒤 사진을 보이는 기간. 지나면 받지 않고 410 이다
 * @param keepFor 받은 사진을 메모리에 두는 기간. 지나면 지운다. 보이는 기간 안이면 다음 요청이 다시 받는다
 * @param failureFor 받지 못한 주소를 기억하는 기간. 그동안 같은 주소를 다시 받지 않는다
 * @param maxPhotoBytes 사진 한 장의 상한
 * @param maxKeptBytes 메모리에 두는 사진 전체의 상한. 넘으면 가장 오래 쓰지 않은 사진부터 지운다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.chat.answer-photo")
public record AnswerPhotoProperties(
    Duration showFor,
    Duration keepFor,
    Duration failureFor,
    Integer maxPhotoBytes,
    Long maxKeptBytes) {


    private static final String PREFIX = "assistant.chat.answer-photo.";

    public AnswerPhotoProperties {
        showFor = positive(showFor, Duration.ofDays(7), "show-for");
        keepFor = positive(keepFor, Duration.ofHours(24), "keep-for");
        failureFor = positive(failureFor, Duration.ofMinutes(10), "failure-for");
        maxPhotoBytes = maxPhotoBytes == null ? 5 * 1024 * 1024 : maxPhotoBytes;
        maxKeptBytes = maxKeptBytes == null ? 64L * 1024 * 1024 : maxKeptBytes;
        if (maxPhotoBytes < 1 || maxKeptBytes < maxPhotoBytes) {
            throw new IllegalStateException(PREFIX + "max-kept-bytes must be at least max-photo-bytes, and both positive");
        }
    }


    private static Duration positive(Duration value, Duration defaultValue, String name) {
        Duration result = value == null ? defaultValue : value;
        if (result.isZero() || result.isNegative()) {
            throw new IllegalStateException(PREFIX + name + " must be positive");
        }
        return result;
    }
}
