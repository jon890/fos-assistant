package com.bifos.assistant.hermes.application.port;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import org.springframework.web.client.RestClientResponseException;

/**
 * Hermes 대시보드나 Runs API 가 요청을 4xx 로 분명히 거절했다.
 *
 * <p>timeout 이나 5xx, 연결 실패와 다르다. 그때는 Hermes 가 이미 반영했을 수 있지만, 4xx 는 반영하지
 * 않은 것이다. 스킬 게시가 이 차이로 새 버전 디렉터리를 지울지 정한다. 오류 코드는 {@link
 * HermesCallFailure} 가 매기는 것과 같아 화면이 보는 응답은 달라지지 않는다.
 */
public class HermesRequestRejected extends ApiException {

    private final int status;
    private final boolean profileUnlisted;
    private final boolean profileConfigConflict;


    public HermesRequestRejected(ErrorCode code, String message, RestClientResponseException cause) {
        this(code, message, cause, false);
    }


    /**
     * 대시보드가 거절했고, 그 까닭이 실행 공간 정책에 없는 profile 인지를 함께 담는다.
     *
     * @param profileUnlisted plugin 이 본문에 {@code reason: unlisted} 를 넣었다(ADR-20261120 / no-local-shell)
     */
    public HermesRequestRejected(
        ErrorCode code, String message, RestClientResponseException cause, boolean profileUnlisted) {
        this(code, message, cause, profileUnlisted, false);
    }


    private HermesRequestRejected(
        ErrorCode code,
        String message,
        RestClientResponseException cause,
        boolean profileUnlisted,
        boolean profileConfigConflict) {
        super(code, message, cause);
        this.status = cause.getStatusCode().value();
        this.profileUnlisted = profileUnlisted;
        this.profileConfigConflict = profileConfigConflict;
    }


    /**
     * 요청은 바르지만 그 profile 의 설정 때문에 쓸 수 없다고 대시보드가 거절했다. plugin 이 본문에
     * {@code code: profile_config_conflict} 를 넣는다.
     */
    public static HermesRequestRejected ofProfileConfigConflict(
        ErrorCode code, String message, RestClientResponseException cause) {
        return new HermesRequestRejected(code, message, cause, false, true);
    }


    /** 대시보드에 보내기 전에 Control Plane 이 같은 뜻으로 멈춘 경우다. 설정은 바뀌지 않았다. */
    public HermesRequestRejected(ErrorCode code, String message, int status, Throwable cause) {
        super(code, message, cause);
        this.status = status;
        this.profileUnlisted = false;
        this.profileConfigConflict = false;
    }


    /** 대시보드가 돌려준 상태 코드다. 보내기 전에 멈췄으면 같은 뜻으로 정한 상태 코드다. */
    public int status() {
        return status;
    }


    /**
     * plugin 이 실행 공간 정책에 없는 profile 이라 거절했다.
     *
     * <p>정책이 없거나 틀린 거절과 구분한다. 참일 때만 그 에이전트의 실행 공간 도구를 꺼도 된다. 정책이 잠깐 틀린 거절을 정책
     * 밖으로 오해하면 모든 에이전트의 셸을 끄게 된다(ADR-20261120 / no-local-shell).
     */
    public boolean profileUnlisted() {
        return profileUnlisted;
    }


    /**
     * 그 profile 의 설정 때문에 쓸 수 없는 거절이다. 운영자가 profile 설정을 고치기 전에는 같은 요청을 다시 보내도 같은 거절이 난다.
     *
     * <p>예: 다른 연결 경로(platform)의 도구 목록이 함께 바뀌는 쓰기. 기다리던 기본 도구는 이 거절이면 다시 시도하지 않는다.
     */
    public boolean profileConfigConflict() {
        return profileConfigConflict;
    }
}
