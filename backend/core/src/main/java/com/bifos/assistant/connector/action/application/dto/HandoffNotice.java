package com.bifos.assistant.connector.action.application.dto;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.notification.domain.NoticeBody;

/**
 * 넘기기를 열 때 낼 알림이다. 제목은 넘기기 종류가 정하고, 같은 종류라도 사람이 할 일이 다르면 여기서 바꾼다.
 *
 * @param title 종류의 제목 대신 쓸 제목. 종류의 제목을 쓰면 null 이다
 * @param body 알림 본문
 */
public record HandoffNotice(String title, NoticeBody body) {

    /** 서비스 이름을 낫표로 감싼 본문이다. 플러그인과 Control Plane 동작의 넘기기가 쓴다. */
    public static HandoffNotice of(String serviceTitle) {
        return of(NoticeBody.label("「" + serviceTitle + "」"));
    }


    /** 종류마다 다른 본문이다. */
    public static HandoffNotice of(NoticeBody body) {
        return new HandoffNotice(null, body);
    }


    /** 비서가 결제를 보낸 뒤 인증만 사람이 하는 넘기기다. 결제 차례라고 하면 사람이 다시 결제할 수 있다. */
    public HandoffNotice paymentSent() {
        return new HandoffNotice(HandoffNeed.PAYMENT_AUTH.title(), body);
    }
}
