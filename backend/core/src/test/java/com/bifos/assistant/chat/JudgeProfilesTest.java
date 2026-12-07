package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.nextturn.application.JudgeProfiles;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.hermes.StubHermesDashboardClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.config.LiveProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 판정 전용 profile 을 처음 판단할 때 만들고 준비를 확인하는지 본다(mid-turn-message 설계 「판정 profile」). */
class JudgeProfilesTest {

    private static final String NAME = "fos-mid-turn-judge";

    private final StubHermesDashboardClient dashboard = new StubHermesDashboardClient();


    private JudgeProfiles judgeProfiles(Path dir) {
        HermesProperties hermes = new HermesProperties(dir.toString(), "https://hermes-dashboard.example.com", "token",
            "https://hermes-listener.example.com", Duration.ofMillis(10), Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1));
        MidTurnProperties properties = new MidTurnProperties(true, NAME, ModelTier.INSTANT, Duration.ofSeconds(10));
        return new JudgeProfiles(LiveProperties.fixed(MidTurnProperties.class, properties), hermes, dashboard, new HermesProfileKeyStore(hermes),
            Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneOffset.UTC));
    }


    @Test
    @DisplayName("판정 profile 이 없으면 판정 틀로 만들고 key 를 두어 그 profile 로 도는 대상을 준다")
    void createsMissingJudgeProfileWithKey(@TempDir Path dir) {
        RuntimeTarget target = judgeProfiles(dir).ensureReady();

        assertThat(dashboard.createdProfiles()).containsExactly(NAME);
        assertThat(dashboard.env(NAME)).containsKeys("API_SERVER_KEY", "API_SERVER_MODEL_NAME");
        assertThat(Files.exists(dir.resolve(NAME))).isTrue();
        assertThat(target.unit()).isEqualTo(NAME);
        assertThat(target.location()).isEqualTo("https://hermes-listener.example.com/p/" + NAME);
    }


    @Test
    @DisplayName("이미 준비된 판정 profile 은 다시 만들지 않고, 준비를 본 뒤에는 대시보드를 다시 묻지 않는다")
    void reusesReadyProfile(@TempDir Path dir) {
        JudgeProfiles profiles = judgeProfiles(dir);
        profiles.ensureReady();
        dashboard.failOnCreate(() -> new IllegalStateException("두 번 만들면 안 된다"));

        profiles.ensureReady();

        assertThat(dashboard.createdProfiles()).containsExactly(NAME);
    }


    @Test
    @DisplayName("같은 이름의 profile 이 판정 조건을 지키지 않으면 판단 실패로 올린다")
    void notReadyProfileFails(@TempDir Path dir) {
        dashboard.createProfile(NAME);

        assertThatThrownBy(() -> judgeProfiles(dir).ensureReady()).isInstanceOf(JudgeProfiles.JudgeProfileNotReady.class);
    }


    @Test
    @DisplayName("만들기가 실패하면 판단 실패로 올리고 다음 판단이 다시 만든다")
    void createFailureIsNotReady(@TempDir Path dir) {
        dashboard.failOnCreate(() -> new IllegalStateException("대시보드가 멈췄다"));

        assertThatThrownBy(() -> judgeProfiles(dir).ensureReady()).isInstanceOf(JudgeProfiles.JudgeProfileNotReady.class);
    }
}
