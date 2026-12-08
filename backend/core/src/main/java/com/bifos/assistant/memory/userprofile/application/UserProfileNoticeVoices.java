package com.bifos.assistant.memory.userprofile.application;

import com.bifos.assistant.memory.userprofile.domain.UserProfile.Formality;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.notification.application.port.NoticeVoices;
import com.bifos.assistant.notification.domain.NoticeVoice;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 켜진 사용자 프로필의 말투와 부를 이름으로 알림 본문의 말투를 정한다. 꺼졌거나 읽지 못하면 존댓말에 호칭 없이 보낸다. */
@Component
@RequiredArgsConstructor
public class UserProfileNoticeVoices implements NoticeVoices {

    private final UserProfileService profiles;


    @Override
    public NoticeVoice voiceOf(Long userId) {
        return profiles.activeQuietly(userId)
            .map(snapshot -> new NoticeVoice(
                snapshot.profile().value(UserProfileField.TONE, Tone.class).map(tone -> tone.formality() == Formality.CASUAL).orElse(false),
                snapshot.profile().value(UserProfileField.NAME, String.class).orElse(null)))
            .orElse(NoticeVoice.DEFAULT);
    }
}
