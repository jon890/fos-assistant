package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.loginattempt.application.dto.WorkLoginAttempt;


/**
 * 간편 로그인의 계정 로그인 탭에 저장값을 넣은 결과다. 팝업이 닫히는 것까지 보아야 끝을 알므로 작업 기록의 결과는 부르는 쪽이 끝을 본 뒤 채운다.
 *
 * @param judged 넣은 뒤의 판정
 * @param workLogId 꺼내기를 남긴 작업 기록 줄. 값을 풀지 않았으면 null 이다
 * @param attempt 이 일이 쓴 자동 로그인 기회. 세지 않은 넣기는 null 이다
 */
public record ProviderFill(Judged judged, Long workLogId, WorkLoginAttempt attempt) {
}
