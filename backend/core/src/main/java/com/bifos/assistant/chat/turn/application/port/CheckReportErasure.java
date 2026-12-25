package com.bifos.assistant.chat.turn.application.port;

/**
 * 사용자가 대화를 지울 때 그 대화에서 돈 살펴보기의 보고를 함께 지우는 port 다. {@code proactive} 가 구현한다.
 *
 * <p>사용자가 지울 때만 부른다. 살펴보기가 끝나 서버가 스스로 지우는 점검 자리의 정리({@code CheckRunSpots})는 부르지 않는다. 다음 살펴보기가 그
 * 보고로 이미 알린 소식을 가리기 때문이다.
 */
public interface CheckReportErasure {

    /** 부르는 쪽의 삭제 트랜잭션 안에서 지운다. 다른 사용자와 다른 대화의 보고는 건드리지 않는다. */
    void eraseReports(Long userId, Long conversationId);
}
