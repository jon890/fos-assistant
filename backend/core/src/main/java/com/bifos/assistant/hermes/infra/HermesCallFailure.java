package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes 호출이 실패한 이유를 오류 코드로 옮긴다.
 *
 * <p>429 만 {@link ErrorCode#HERMES_BUSY} 로 나누고 나머지는 모두 {@link ErrorCode#HERMES_UNAVAILABLE}
 * 이다. 공유 gateway 는 동시 실행 한도를 모든 profile 이 나눠 쓰므로, 붐벼서 거절당한 것과 Hermes 에
 * 닿지 못한 것을 사용량 기록에서 구분할 수 있어야 한다.
 *
 * <p>여기서 다시 보내지 않는다. 한도에 닿은 상태에서 다시 보내면 한도를 더 밀어붙인다. 다시 보낼지는
 * 사람이 정한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HermesCallFailure {

    /** 격리 실행 공간이 준비되지 않았을 때 plugin 이 409 응답의 {@code code} 칸에 싣는 값이다. */
    private static final String SANDBOX_UNAVAILABLE_CODE = "sandbox_unavailable";

    /** 셸과 파일 도구를 켜는 설정 쓰기가 실행 공간이 없어 거절됐을 때 쓰는 메시지다. */
    private static final String SANDBOX_UNAVAILABLE_MESSAGE = "the isolated shell workspace is not configured";
    /** 정책에 없는 profile 이라 거절했을 때 plugin 이 넣는 {@code reason} 값이다. */
    private static final String SANDBOX_UNLISTED_REASON = "unlisted";
    /** profile 설정 때문에 쓸 수 없을 때 plugin 이 400 응답의 {@code code} 칸에 넣는 값이다. */
    private static final String CONFIG_CONFLICT_CODE = "profile_config_conflict";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 원인 사슬을 따라 내려가는 깊이의 상한이다. 순환하는 사슬에서 멈추게 한다. */
    private static final int MAX_CAUSE_DEPTH = 8;


    public static ApiException of(RestClientException cause, String message) {
        return new ApiException(codeOf(cause), message, cause);
    }


    /**
     * 4xx 는 {@link HermesRequestRejected} 로, 나머지는 {@link #of} 와 같게 옮긴다.
     *
     * <p>거절과 닿지 못함을 부르는 쪽이 갈라야 할 때 쓴다. 오류 코드는 어느 쪽이든 같다.
     */
    public static ApiException ofDistinguishingRejection(RestClientException cause, String message) {
        if (cause instanceof RestClientResponseException response
            && response.getStatusCode().is4xxClientError()) {
            return new HermesRequestRejected(codeOf(cause), message, response);
        }
        return of(cause, message);
    }


    /**
     * plugin 이 격리 실행 공간이 준비되지 않아 설정 쓰기를 거절했으면 그 거절을 돌려준다(ADR-086).
     *
     * <p>409 이고 응답 본문 JSON 의 {@code code} 칸이 {@link #SANDBOX_UNAVAILABLE_CODE} 일 때만 값이 있다. 본문을
     * 글자로 찾지 않는다. {@code detail} 같은 다른 칸에 같은 낱말이 들어 있어도 다른 거절로 본다. 돌려주는 예외는
     * 거절이라는 사실을 지키고 오류 코드만 {@link ErrorCode#AGENT_SANDBOX_UNAVAILABLE} 로 바꾼다. 본문의 {@code reason} 이
     * {@code unlisted} 면 정책 밖 표시를 켠다.
     */
    public static Optional<HermesRequestRejected> sandboxRejection(RestClientException cause) {
        if (!(cause instanceof RestClientResponseException response)
            || response.getStatusCode().value() != HttpStatus.CONFLICT.value()) {
            return Optional.empty();
        }
        boolean unlisted;
        try {
            JsonNode body = JSON.readTree(response.getResponseBodyAsString());
            JsonNode code = body == null ? null : body.get("code");
            if (code == null || !code.isTextual() || !SANDBOX_UNAVAILABLE_CODE.equals(code.asText())) {
                return Optional.empty();
            }
            JsonNode reason = body.get("reason");
            unlisted = reason != null && reason.isTextual() && SANDBOX_UNLISTED_REASON.equals(reason.asText());
        } catch (JacksonException ex) {
            return Optional.empty();
        }
        return Optional.of(new HermesRequestRejected(
            ErrorCode.AGENT_SANDBOX_UNAVAILABLE, SANDBOX_UNAVAILABLE_MESSAGE, response, unlisted));
    }


    /**
     * plugin 이 그 profile 의 설정 때문에 도구 목록을 쓸 수 없다고 거절했으면 그 거절을 돌려준다.
     *
     * <p>400 이고 응답 본문 JSON 의 {@code code} 칸이 {@link #CONFIG_CONFLICT_CODE} 일 때만 값이 있다. 오류 코드는
     * {@link #of} 와 같아 화면이 보는 응답은 달라지지 않는다. 이 칸을 모르는 옛 plugin 의 같은 거절은 값이 없다.
     */
    public static Optional<HermesRequestRejected> configConflict(RestClientException cause, String message) {
        if (!(cause instanceof RestClientResponseException response)
            || response.getStatusCode().value() != HttpStatus.BAD_REQUEST.value()) {
            return Optional.empty();
        }
        try {
            JsonNode body = JSON.readTree(response.getResponseBodyAsString());
            JsonNode code = body == null ? null : body.get("code");
            if (code == null || !code.isTextual() || !CONFIG_CONFLICT_CODE.equals(code.asText())) {
                return Optional.empty();
            }
        } catch (JacksonException ex) {
            return Optional.empty();
        }
        return Optional.of(HermesRequestRejected.ofProfileConfigConflict(codeOf(cause), message, response));
    }


    /**
     * 대시보드 호출의 실패를 원문 없이 까닭만 담은 {@link DashboardCallFailed} 로 옮긴다. 응답 상태가 있으면 그 상태, 시간 한도를 넘었으면
     * 시간 초과, 닿지 못했으면 바닥 예외의 클래스 이름이 든 연결 실패, 본문을 읽지 못했으면 틀린 응답이다.
     */
    static DashboardCallFailed dashboard(RestClientException cause) {
        if (cause instanceof RestClientResponseException response) {
            return DashboardCallFailed.httpStatus(response.getStatusCode().value());
        }
        if (cause instanceof ResourceAccessException) {
            Throwable root = cause;
            for (int depth = 0; root.getCause() != null && root.getCause() != root && depth < MAX_CAUSE_DEPTH; depth++) {
                root = root.getCause();
                if (root instanceof SocketTimeoutException || root instanceof HttpTimeoutException) {
                    return DashboardCallFailed.timeout();
                }
            }
            return DashboardCallFailed.transport(root.getClass().getSimpleName());
        }
        return DashboardCallFailed.malformed("body");
    }


    private static ErrorCode codeOf(RestClientException cause) {
        if (cause instanceof RestClientResponseException response
            && response.getStatusCode().value() == HttpStatus.TOO_MANY_REQUESTS.value()) {
            return ErrorCode.HERMES_BUSY;
        }
        return ErrorCode.HERMES_UNAVAILABLE;
    }
}
