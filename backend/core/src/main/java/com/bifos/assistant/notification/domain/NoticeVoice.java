package com.bifos.assistant.notification.domain;

/**
 * 알림을 받는 사람의 말투와 부를 이름이다.
 *
 * @param casual 반말을 골랐는가
 * @param name 부를 이름. 없으면 null
 */
public record NoticeVoice(boolean casual, String name) {

    /** 존댓말에 호칭 없이 보낸다. 프로필이 꺼졌거나 읽지 못했을 때다. */
    public static final NoticeVoice DEFAULT = new NoticeVoice(false, null);
}
