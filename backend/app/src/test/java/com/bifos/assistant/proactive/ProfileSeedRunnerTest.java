package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import com.bifos.assistant.memory.userprofile.infra.UserProfileCodec;
import com.bifos.assistant.memory.userprofile.infra.repository.UserProfileRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.organize.application.service.ProfileSeedRunner;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 사용자 프로필 처음 나누기 실행기(docs/features/memory/user-profile/design.md 의 「처음 나누기(PR2)」, 설계 DECISION9)를 대역 Hermes 의 결과 블록으로
 * 돌린다. 결과 검사와 적기의 세부는 {@code UserProfileSeedingTest} 가 본다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class ProfileSeedRunnerTest extends ProactiveTestSupport {

    private static final String NAME_QUOTE = "지수라고 불러 줘.";

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    ProfileSeedRunner runner;

    @Autowired
    LiveProperties<MemoryOrganizeProperties> properties;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    UserProfileService profiles;

    @Autowired
    UserProfileRepository profileRepository;

    private CurrentUser user;


    @BeforeEach
    void prepareSeed() {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(true));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primaries.make(user, newAgent(user));
    }


    @Test
    @DisplayName("주인의 하루 한도가 다해 열지 못한 처음 나누기는 살펴보기 줄도 시도도 남기지 않는다")
    void exhaustedQuotaIsNotAnAttempt() throws Exception {
        memoryService.create(user, MemoryScope.USER, "호칭", NAME_QUOTE, true);
        quotas.changeLimit(user.id(), 0L);

        tick();

        assertThat(seedChecks()).isEmpty();
        assertThat(progress().seed().attempts()).isZero();
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("스위치가 꺼져 있으면 나눌 기억이 있는 사용자도 열지 않고 프로필도 켜지 않는다")
    void switchOffDoesNothing() throws Exception {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(false));
        memoryService.create(user, MemoryScope.USER, "호칭", NAME_QUOTE, true);

        tick();

        assertThat(seedChecks()).isEmpty();
        assertThat(profiles.active(user.id())).isFalse();
    }


    @Test
    @DisplayName("결과 블록을 받으면 가림과 확인 전 칸을 적고 답을 대화에 남기지 않으며, 다음 차례에 모델 없이 끝내 프로필을 켠다")
    void seedsThenActivates() throws Exception {
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭과 음식", NAME_QUOTE + " 매운 건 못 먹어", true);
        answerWith("다 봤다.\n<profile-seed>\n[{\"id\":" + memory.id() + ",\"revision\":" + memory.revision()
            + ",\"quotes\":[{\"field\":\"name\",\"text\":\"" + NAME_QUOTE + "\"}],\"values\":{\"name\":\"지수\"},"
            + "\"title\":\"음식\",\"summary\":\"매운 것을 못 먹는다\"}]\n</profile-seed>");

        tick();

        ProactiveCheck check = onlySeedCheck();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
        assertThat(check.writesAllowed()).isFalse();
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.instructions()).contains("프로필 처음 나누기", "<profile-seed>", "가족");
        assertThat(sent.input()).contains("<external-data>", "번호 " + memory.id(), NAME_QUOTE);
        assertThat(holds.holdOf(memories.findById(memory.id()).orElseThrow()).orElseThrow().heldFields()).containsExactly("name");
        assertThat(profiles.read(user.id()).profile().stateOf(UserProfileField.NAME)).isEqualTo("PENDING");
        assertThat(progress().seed().attempts()).as("결과를 적으면 실패 수를 되돌린다").isZero();
        assertThat(profiles.active(user.id())).isFalse();

        tick();

        assertThat(seedChecks()).as("끝낼 차례는 모델을 부르지 않는다").hasSize(1);
        assertThat(profiles.active(user.id())).isTrue();
    }


    @Test
    @DisplayName("실행이 실패하면 seed.attempts 가 늘고 프로필은 꺼진 채이며, 결과 블록이 없는 답도 같은 묶음을 다시 본다")
    void failedRunCountsAttempt() throws Exception {
        Memory memory = memoryService.create(user, MemoryScope.USER, "호칭", NAME_QUOTE, true);
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        tick();

        assertThat(onlySeedCheck().status()).isEqualTo(CheckStatus.FAILED);
        assertThat(progress().seed().attempts()).isEqualTo(1);
        assertThat(profiles.active(user.id())).isFalse();
        assertThat(holds.holdOf(memories.findById(memory.id()).orElseThrow())).isEmpty();

        answerWith("블록을 잊었다");
        tick();

        assertThat(seedChecks()).extracting(ProactiveCheck::outcome).last().isEqualTo(CheckOutcome.INVALID_RESULT);
        assertThat(progress().seed().attempts()).isEqualTo(2);
        assertThat(stub().received().getLast().input()).as("같은 묶음을 다시 본다").contains("번호 " + memory.id());
        assertThat(profiles.active(user.id())).isFalse();
    }


    private void tick() throws InterruptedException {
        runner.runFor(List.of(users.findById(user.id()).orElseThrow()));
        awaitIdle();
    }


    private UserProfileProgress progress() {
        return UserProfileCodec.decodeProgress(profileRepository.findProgress(user.id()).orElse(null));
    }


    private void answerWith(String output) {
        stub().willAnswer(command -> HermesRunResult.of("run-" + UUID.randomUUID(), null, "completed", output, "model", "provider", TokenUsage.empty()));
    }


    private List<ProactiveCheck> seedChecks() {
        return checks.findAll().stream()
            .filter(row -> row.userId().equals(user.id()) && row.trigger() == CheckTrigger.PROFILE_SEED)
            .toList();
    }


    private ProactiveCheck onlySeedCheck() {
        List<ProactiveCheck> rows = seedChecks();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
