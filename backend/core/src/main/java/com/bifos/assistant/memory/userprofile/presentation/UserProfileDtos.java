package com.bifos.assistant.memory.userprofile.presentation;

import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps.Visit;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 「내 프로필」 과 온보딩 API 의 응답이다. 모양은 {@code contracts/control-plane/platform/user-profile.yaml} 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserProfileDtos {

    /**
     * 내 프로필이다. 칸마다 값과 상태({@code CONFIRMED}, {@code PENDING}, {@code EMPTY})를 낸다.
     *
     * @param active 처음 나누기가 끝나 프로필이 켜졌는가. 거짓이면 쓰기가 {@code PROFILE_NOT_READY} 다
     * @param limits 칸 상한. 화면이 입력 길이를 정한다
     */
    public record UserProfileView(
        boolean active,
        NameField name,
        ToneField tone,
        PlaceField place,
        DatesField dates,
        WorkField work,
        Map<String, Integer> limits) {

        static UserProfileView from(UserProfileSnapshot snapshot) {
            UserProfile profile = snapshot.profile();
            return new UserProfileView(
                snapshot.active(),
                new NameField(profile.value(UserProfileField.NAME, String.class).orElse(null), profile.stateOf(UserProfileField.NAME)),
                new ToneField(profile.value(UserProfileField.TONE, Tone.class).orElse(null), profile.stateOf(UserProfileField.TONE)),
                new PlaceField(profile.value(UserProfileField.PLACE, Place.class).orElse(null), profile.stateOf(UserProfileField.PLACE)),
                new DatesField(profile.value(UserProfileField.DATES, Dates.class).orElse(null), profile.stateOf(UserProfileField.DATES)),
                new WorkField(profile.value(UserProfileField.WORK, Work.class).orElse(null), profile.stateOf(UserProfileField.WORK)),
                UserProfileValues.LIMITS);
        }
    }

    /** 부를 이름 칸이다. 빈 칸이면 값이 null 이다. */
    public record NameField(String value, String state) {
    }

    /** 말투 칸이다. */
    public record ToneField(Tone value, String state) {
    }

    /** 지역과 시간대 칸이다. */
    public record PlaceField(Place value, String state) {
    }

    /** 생일과 기념일 칸이다. */
    public record DatesField(Dates value, String state) {
    }

    /** 직업과 회사 칸이다. */
    public record WorkField(Work value, String state) {
    }

    /**
     * 온보딩 진행이다.
     *
     * @param remaining 남은 단계 키
     * @param autoOpen 이번 접속에 단계 창을 띄운다
     * @param banner 「프로필 채우기 이어 하기」 띠를 보인다
     */
    public record OnboardingView(boolean active, List<String> remaining, boolean autoOpen, boolean banner) {

        static OnboardingView from(boolean active, Visit visit) {
            return new OnboardingView(active, visit.remaining(), visit.autoOpen(), visit.banner());
        }
    }

    /** 단계를 끝낼 때의 본문이다. {@code result} 는 {@code DONE} 이나 {@code SKIPPED} 다. */
    public record OnboardingStepRequest(String result) {
    }
}
