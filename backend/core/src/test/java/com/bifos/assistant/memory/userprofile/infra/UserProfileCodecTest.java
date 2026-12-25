package com.bifos.assistant.memory.userprofile.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Anniversary;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Formality;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.MonthDay;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Onboarding;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Retry;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress.Seed;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 프로필과 진행 상태가 DB 에 저장되는 글을 글자 그대로 고정한다. */
class UserProfileCodecTest {

    private static final Instant AT = Instant.parse("2026-12-01T00:00:00Z");


    @Test
    @DisplayName("프로필의 저장 글은 칸 차례와 이름이 그대로고, 확인한 칸에는 기억 번호와 갱신 시각 칸이 없다")
    void keepsStoredProfileText() {
        UserProfile profile = UserProfile.empty()
            .with(UserProfileField.NAME, new Slot("지수", SlotState.PENDING, List.of(3L, 5L), AT))
            .with(UserProfileField.TONE, Slot.confirmed(new Tone(Formality.POLITE, null)))
            .with(UserProfileField.DATES, Slot.confirmed(new Dates(new MonthDay(3, 2), List.of(new Anniversary("결혼기념일", 5, 20, null)))));

        String stored = UserProfileCodec.encodeProfile(profile);

        assertThat(stored).isEqualTo("{\"version\":1,"
            + "\"name\":{\"value\":\"지수\",\"state\":\"PENDING\",\"memoryIds\":[3,5],\"sourceUpdatedAt\":\"2026-12-01T00:00:00Z\"},"
            + "\"tone\":{\"value\":{\"formality\":\"POLITE\",\"length\":null},\"state\":\"CONFIRMED\"},"
            + "\"dates\":{\"value\":{\"birthday\":{\"month\":3,\"day\":2},"
            + "\"anniversaries\":[{\"name\":\"결혼기념일\",\"month\":5,\"day\":20,\"year\":null}]},\"state\":\"CONFIRMED\"}}");
        assertThat(UserProfileCodec.decodeProfile(stored)).isEqualTo(profile);
    }


    @Test
    @DisplayName("진행 상태의 저장 글은 처음 나누기를 시작하지 않았으면 seed 칸이 없고, 시작했으면 비지 않은 칸만 더한다")
    void keepsStoredProgressText() {
        assertThat(UserProfileCodec.encodeProgress(UserProfileProgress.empty())).isEqualTo("{\"version\":1,"
            + "\"onboarding\":{\"done\":[],\"skipped\":[],\"autoOpens\":0,\"knownSteps\":[]},\"asked\":[]}");
        assertThat(UserProfileCodec.encodeProgress(new UserProfileProgress(new Seed("DONE", 0, null), null, List.of("name")))).isEqualTo("{\"version\":1,"
            + "\"seed\":{\"state\":\"DONE\",\"attempts\":0,\"cursor\":null},"
            + "\"onboarding\":{\"done\":[],\"skipped\":[],\"autoOpens\":0,\"knownSteps\":[]},\"asked\":[\"name\"]}");

        UserProfileProgress full = new UserProfileProgress(
            new Seed("PENDING", 2, 7L, AT, List.of(new Retry(9L, 1)), 4L), new Onboarding(List.of("name"), List.of("tone"), 1, List.of("name")), List.of());
        String stored = UserProfileCodec.encodeProgress(full);

        assertThat(stored).isEqualTo("{\"version\":1,"
            + "\"seed\":{\"state\":\"PENDING\",\"attempts\":2,\"cursor\":7,\"startedAt\":\"2026-12-01T00:00:00Z\","
            + "\"retry\":[{\"memoryId\":9,\"tries\":1}],\"recheckCursor\":4},"
            + "\"onboarding\":{\"done\":[\"name\"],\"skipped\":[\"tone\"],\"autoOpens\":1,\"knownSteps\":[\"name\"]},\"asked\":[]}");
        assertThat(UserProfileCodec.decodeProgress(stored)).isEqualTo(full);
    }
}
