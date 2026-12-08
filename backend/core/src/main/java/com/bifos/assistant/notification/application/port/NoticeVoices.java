package com.bifos.assistant.notification.application.port;

import com.bifos.assistant.notification.domain.NoticeVoice;

/**
 * 알림을 받는 사람의 말투와 부를 이름을 읽는다. {@code notification} 은 사용자 프로필보다 아래라 프로필 쪽이 구현한다.
 *
 * <p>잠그지 않는 읽기다. 프로필이 꺼졌거나, 빈 칸이거나, 읽지 못하면 {@link NoticeVoice#DEFAULT} 를 낸다. 알림 저장을 실패시키지 않는다.
 */
public interface NoticeVoices {

    NoticeVoice voiceOf(Long userId);
}
