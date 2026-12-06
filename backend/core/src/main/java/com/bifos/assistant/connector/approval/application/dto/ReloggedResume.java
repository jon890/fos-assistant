package com.bifos.assistant.connector.approval.application.dto;

/** 저장한 로그인으로 다시 로그인을 마친 기다림을 Control Plane 이 이어 간 결과다(in-chat-login 설계 「PR3 승인한 주문서 채우기」). */
public enum ReloggedResume {
    /** 같은 승인으로 이어 가기를 보냈다. 결과는 자동 turn 으로 전한다. */
    STARTED,
    /** 수명이 다했거나 브라우저가 꺼졌거나 연결이 바뀌어 기다림을 끝냈다. 끝낸 결과는 자동 turn 으로 전한다. */
    ENDED,
    /** 이어 가지 않았고 기다림은 그대로다. 넘기기가 아직 열려 있으면 부르는 쪽이 카드와 알림을 낸다. */
    KEPT
}
