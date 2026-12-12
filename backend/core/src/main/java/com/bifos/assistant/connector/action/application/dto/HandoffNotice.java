package com.bifos.assistant.connector.action.application.dto;

import com.bifos.assistant.notification.domain.NoticeBody;

/**
 * 넘기기를 열 때 낼 알림의 본문이다. 제목은 넘기기 종류가 정하므로 여기 두지 않는다. 알리지 않는 넘기기는 {@link #quiet()} 다.
 *
 * @param body 알림 본문. 알리지 않으면 null
 */
public record HandoffNotice(NoticeBody body) {

    /** 서비스 이름을 낫표로 감싼 본문이다. 플러그인과 Control Plane 동작의 넘기기가 쓴다. */
    public static HandoffNotice of(String serviceTitle) {
        return new HandoffNotice(NoticeBody.label("「" + serviceTitle + "」"));
    }


    /** 종류마다 다른 본문이다. */
    public static HandoffNotice of(NoticeBody body) {
        return new HandoffNotice(body);
    }


    /** 사람이 할 것이 없어 알리지 않는 넘기기다. 카드와 변경 사건은 낸다. */
    public static HandoffNotice quiet() {
        return new HandoffNotice(null);
    }


    public boolean silent() {
        return body == null;
    }
}
