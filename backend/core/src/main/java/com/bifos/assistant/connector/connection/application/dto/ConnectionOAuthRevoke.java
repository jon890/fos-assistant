package com.bifos.assistant.connector.connection.application.dto;

/**
 * 단추 연결을 해제할 때 서비스 쪽 허락을 취소한 결과다(스펙 REQ8). 취소가 실패해도 해제는 끝난다.
 *
 * @param settingsUrl 사용자가 허락을 직접 거둘 수 있는 서비스의 설정 화면. {@code FAILED} 일 때만 있고, 선언을 알 수 없으면 null
 * @param installSettingsUrl 앱 설치를 지울 수 있는 화면. 설치가 따로 남는 서비스(GitHub App)만 있고 취소가 성공해도 담는다
 * @param sharedApp 같은 사용자의 다른 연결도 함께 끊길 수 있어 허락 취소를 건너뛰었으면 참. 화면은 직접 취소를 안내하지 않는다
 */
public record ConnectionOAuthRevoke(Status status, String settingsUrl, String installSettingsUrl, boolean sharedApp) {

    /** 다른 연결과 상관없이 취소했거나 취소하지 못한 결과다. */
    public ConnectionOAuthRevoke(Status status, String settingsUrl, String installSettingsUrl) {
        this(status, settingsUrl, installSettingsUrl, false);
    }


    /** 취소의 결과 종류다. 소문자로 응답에 나간다. */
    public enum Status {
        /** 서비스가 허락을 취소했다. */
        REVOKED,
        /** 취소하지 못했거나 다른 연결을 보호하려고 건너뛰었다. */
        FAILED
    }
}
