package com.bifos.assistant.connector.approval.application.dto;

/**
 * 도는 발화의 지시가 그 쓰기를 시켰다는 답이다.
 *
 * @param targetId 예약에 저장한 쓸 곳의 번호. 정하지 않았거나 읽지 못하면 null 이고, 쓸 곳을 선언한 도구는 열리지 않는다
 */
public record DirectedGrant(String targetId) {

    /** 번호를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "DirectedGrant[targeted=" + (targetId != null) + "]";
    }
}
