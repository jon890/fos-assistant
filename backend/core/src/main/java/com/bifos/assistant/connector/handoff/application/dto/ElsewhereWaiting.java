package com.bifos.assistant.connector.handoff.application.dto;

import java.util.UUID;

/**
 * 기본 대화가 아닌 대화 하나에서 사람을 기다리는 것의 수다. 기본 대화의 옆 패널 「다른 대화에서 기다리는 것」 이 이 대화의 승인 카드와 넘기기 카드를
 * 그 대화 번호로 다시 읽어 그린다.
 *
 * @param conversationId 그 대화의 공개 식별자
 * @param title 그 대화의 제목. 모델이 지은 글일 수 있어 화면은 평문으로 그린다
 * @param approvals 답을 기다리는 승인 줄({@code PENDING})과 결과를 모르는 줄({@code UNKNOWN})의 수
 * @param handoffs 닫히지 않은 넘기기의 수
 */
public record ElsewhereWaiting(UUID conversationId, String title, int approvals, int handoffs) {

    /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ElsewhereWaiting[conversationId=" + conversationId + ", approvals=" + approvals + ", handoffs=" + handoffs + "]";
    }
}
