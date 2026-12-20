package com.bifos.assistant.shared.error;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.slf4j.Logger;

/**
 * 클라이언트에 돌려준 {@link ApiException} 을 상태에 맞는 수준으로 남긴다.
 *
 * <p>5xx 는 ERROR 로 남기고 {@link FailureCause} 의 원인 요약을 붙인다. 외부 사진 서버의 HTTP 응답으로 인한 실패는 WARN 으로 남긴다. 원인을 붙여 만든
 * 예외가 많은데, 코드와 메시지만 남기면 무엇이 실패했는지 알 수 없다. 4xx 는 요청이 잘못됐거나 상태가 맞지 않은 것이라
 * INFO 로 남긴다. 메시지는 응답 본문과 같은 글이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ApiExceptionLog {

    /** {@code event} 는 어디서 돌려줬는지 나타내는 고정 글이다. */
    public static void log(Logger logger, String event, ApiException ex) {
        if (ex.code() == ErrorCode.IMAGE_SOURCE_LINK_FAILED && FailureCause.hasExternalHttpResponse(ex)) {
            logger.warn("{} code={} message={} cause={}",
                event, ex.code(), ex.getMessage(), FailureCause.summarize(ex));
            return;
        }
        if (ex.code().status().is5xxServerError()) {
            logger.error("{} code={} message={} cause={}",
                event, ex.code(), ex.getMessage(), FailureCause.summarize(ex));
            return;
        }
        logger.info("{} code={} message={}", event, ex.code(), ex.getMessage());
    }
}
