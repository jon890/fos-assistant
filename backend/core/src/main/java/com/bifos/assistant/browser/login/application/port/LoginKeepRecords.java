package com.bifos.assistant.browser.login.application.port;

import java.util.List;

/**
 * 로그인이 끝날 때 서버가 로그인 상태 유지를 켠 사이트를 그 로그인을 넘긴 실행에 적는다(docs/features/browser/login-keep/design.md 「켠 사실의
 * 기록」). 실행 기록은 {@code browser} 보다 위 패키지인 {@code usage} 가 가지므로 {@code usage.execution.application} 의 {@code ModelTraceWriter}
 * 가 구현한다.
 */
public interface LoginKeepRecords {

    /**
     * @param userId 로그인한 사용자
     * @param originExecutionId 로그인을 넘긴 실행이나 다시 로그인을 부른 실행
     * @param sites 켠 사이트의 등록 도메인. 비어 있지 않다
     */
    void kept(Long userId, Long originExecutionId, List<String> sites);
}
