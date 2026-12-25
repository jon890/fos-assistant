package com.bifos.assistant.browser.login.application.port;

/**
 * 승인된 공용 작업 지식이 로그인 값을 저장하지 말라고 표시한 사이트인지 알린다(docs/features/connectors/card-statement/design.md 의 「누가
 * 정하는가」). 작업 지식은 {@code browser} 보다 위 패키지인 {@code memory} 가 가지므로 {@code memory.taskknowledge.application} 이 구현한다.
 */
public interface LoginValueRules {

    /**
     * @param site 값을 넣는 화면의 등록 도메인
     * @return 표시가 있으면 참. 작업 지식을 읽지 못하면 던지고, 부르는 쪽은 저장하지 않는다
     */
    boolean never(String site);
}
