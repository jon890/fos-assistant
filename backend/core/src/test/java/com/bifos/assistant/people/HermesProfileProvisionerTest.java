package com.bifos.assistant.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.StubHermesDashboardClient;
import com.bifos.assistant.hermes.StubHermesDashboardClient.EnvWrite;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.application.dto.AgentTokenView;
import com.bifos.assistant.mcp.application.dto.IssuedToken;
import com.bifos.assistant.people.application.HermesProfileProvisioner;
import com.bifos.assistant.people.application.ProfileKeyFactory;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** profile 을 만드는 순서와 실패했을 때 되돌리는 것을 본다. */
class HermesProfileProvisionerTest {

    private static final String PROFILE = "kid";

    /** 발급한 토큰 원문으로 돌려줄 정해진 값이다. {@code .env} 에 이 값이 그대로 들어가야 한다. */
    private static final String RAW_TOKEN = "issued-raw-token";

    private final StubHermesDashboardClient dashboard = new StubHermesDashboardClient();
    private final AgentTokenService tokens = mock(AgentTokenService.class);


    @BeforeEach
    void setUp() {
        when(tokens.issue(anyString(), anyString())).thenReturn(new IssuedToken(
            new AgentTokenView(1L, PROFILE, "label", Instant.EPOCH, null, null), RAW_TOKEN));
    }


    private HermesProfileKeyStore keyStoreAt(Path dir) {
        return new HermesProfileKeyStore(TestHermesProperties.of(
            dir.toString(),
            "https://hermes-dashboard.example.com",
            "test-dashboard-token",
            "https://hermes-listener.example.com",
            Duration.ofMillis(10),
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            Duration.ofSeconds(1)));
    }


    private HermesProfileProvisioner provisionerAt(Path dir) {
        return new HermesProfileProvisioner(dashboard, keyStoreAt(dir), new ProfileKeyFactory(), tokens);
    }


    @Test
    @DisplayName("profile 과 key 파일을 만들고 같은 key 를 env 에 넣는다")
    void createsProfileAndKeyFileAndPutsSameKeyInEnv(@TempDir Path dir) {
        provisionerAt(dir).provision(PROFILE);

        assertThat(dashboard.createdProfiles()).containsExactly(PROFILE);
        assertThat(dir.resolve(PROFILE)).exists();
        assertThat(keyStoreAt(dir).resolve(PROFILE))
            .isEqualTo(dashboard.env(PROFILE).get("API_SERVER_KEY"));
    }


    @Test
    @DisplayName("env 에 넣는 것은 MCP 토큰과 모델 이름과 key 셋뿐이다")
    void envHoldsOnlyMcpTokenModelNameAndKeySet(@TempDir Path dir) {
        provisionerAt(dir).provision(PROFILE);

        Map<String, String> env = dashboard.env(PROFILE);
        assertThat(env.keySet())
            .containsExactlyInAnyOrder("MCP_FOS_ASSISTANT_API_KEY", "API_SERVER_MODEL_NAME", "API_SERVER_KEY");
        assertThat(env.get("API_SERVER_MODEL_NAME")).isEqualTo(PROFILE);
    }


    /**
     * 만들기 요청 안에서 gateway 가 MCP 에 붙는다. 그때 토큰이 없으면 연결이 실패하고 Hermes 가 다시 붙기를 미뤄 첫 대화가 도구 없이
     * 돈다. 그래서 토큰을 만들기 전에 발급해 만들기 요청에 함께 보내고, 뒤의 env 쓰기에는 넣지 않는다.
     */
    @Test
    @DisplayName("MCP 토큰을 만들기 전에 발급해 만들기 요청에 함께 보낸다")
    void issuesMcpTokenBeforeCreateAndSendsItWithCreate(@TempDir Path dir) {
        // 발급이 불린 시점에 profile 이 아직 만들어지지 않았는지를 그 자리에서 기록한다.
        List<String> createdWhenIssued = new ArrayList<>();
        when(tokens.issue(anyString(), anyString())).thenAnswer(call -> {
            createdWhenIssued.addAll(dashboard.createdProfiles());
            return new IssuedToken(new AgentTokenView(1L, PROFILE, "label", Instant.EPOCH, null, null), RAW_TOKEN);
        });

        provisionerAt(dir).provision(PROFILE);

        verify(tokens).issue(eq(PROFILE), anyString());
        assertThat(createdWhenIssued).as("토큰을 발급할 때 이미 만든 profile").isEmpty();
        assertThat(dashboard.env(PROFILE).get("MCP_FOS_ASSISTANT_API_KEY")).isEqualTo(RAW_TOKEN);
        assertThat(dashboard.envWrites())
            .extracting(EnvWrite::profile, EnvWrite::key)
            .containsExactly(
                tuple(PROFILE, "API_SERVER_MODEL_NAME"),
                tuple(PROFILE, "API_SERVER_KEY"));
        verify(tokens, never()).revokeAllFor(anyString());
    }


    /** 이름이 이미 쓰이면 그 이름의 profile 이 쓰는 토큰은 살아 있어야 한다. 방금 발급한 토큰만 거둔다. */
    @Test
    @DisplayName("만들지 못하면 방금 발급한 토큰만 폐기한다")
    void revokesOnlyIssuedTokenWhenCreateFails(@TempDir Path dir) {
        dashboard.failOnCreate(StubHermesDashboardClient::nameTaken);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        verify(tokens).revokeIssued(1L);
        verify(tokens, never()).revokeAllFor(anyString());
    }


    /**
     * 공유 listener 를 쓰는 profile 이 listener 설정을 가지면 gateway 가 뜰 때 그 profile 을 건너뛴다.
     *
     * <p>건너뛴 것은 기동 로그에만 남고, 그 사람이 처음 대화할 때에야 드러난다. 그래서 여기서 고정한다.
     */
    @Test
    @DisplayName("listener 설정을 env 에 넣지 않는다")
    void doesNotPutListenerSettingsInEnv(@TempDir Path dir) {
        provisionerAt(dir).provision(PROFILE);

        assertThat(dashboard.env(PROFILE))
            .doesNotContainKeys("API_SERVER_ENABLED", "API_SERVER_HOST", "API_SERVER_PORT");
    }


    @Test
    @DisplayName("이미 있는 이름이면 만들지 않고 그대로 알린다")
    void reportsExistingNameAsIsWithoutCreating(@TempDir Path dir) {
        dashboard.failOnCreate(StubHermesDashboardClient::nameTaken);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROFILE_EXISTS);
        assertThat(dashboard.deletedProfiles()).isEmpty();
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    @Test
    @DisplayName("env 를 쓰다 실패하면 토큰을 폐기하고 profile 을 거두고 key 파일을 남기지 않는다")
    void revokesTokenReclaimsProfileAndLeavesNoKeyFileWhenEnvWriteFails(@TempDir Path dir) {
        dashboard.failOnPutEnv(() -> new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down"));

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROVISION_FAILED);
        verify(tokens).revokeAllFor(PROFILE);
        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    /** 토큰을 폐기하지 못했으면 다 거둔 것이 아니다. 원래 오류를 그대로 올리고 profile 은 그래도 거둔다. */
    @Test
    @DisplayName("토큰을 폐기하지 못하면 원래 오류가 올라오고 profile 은 거둔다")
    void rethrowsOriginalErrorAndReclaimsProfileWhenTokenCannotBeRevoked(@TempDir Path dir) {
        ApiException original = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down");
        dashboard.failOnPutEnv(() -> original);
        doThrow(new IllegalStateException("database is down")).when(tokens).revokeAllFor(PROFILE);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isSameAs(original);
        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    @Test
    @DisplayName("거두면 토큰을 profile 보다 먼저 폐기하고 key 파일을 지운다")
    void reclaimRevokesTokenBeforeProfileAndDeletesKeyFile(@TempDir Path dir) {
        HermesProfileProvisioner provisioner = provisionerAt(dir);
        provisioner.provision(PROFILE);
        // 토큰 폐기가 불린 시점에 profile 이 아직 지워지지 않았는지를 그 자리에서 기록한다.
        List<String> deletedWhenRevoked = new ArrayList<>();
        doAnswer(call -> {
            deletedWhenRevoked.addAll(dashboard.deletedProfiles());
            return null;
        })
            .when(tokens)
            .revokeAllFor(PROFILE);

        provisioner.deprovision(PROFILE);

        verify(tokens).revokeAllFor(PROFILE);
        assertThat(deletedWhenRevoked).as("토큰을 폐기할 때 이미 지워진 profile").isEmpty();
        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    /** 부르는 쪽이 에이전트를 지우지 않도록 profile 을 지우지 못한 오류를 그대로 올린다. */
    @Test
    @DisplayName("거두다 profile 을 지우지 못하면 그 오류가 올라온다")
    void rethrowsErrorWhenProfileCannotBeDeletedDuringReclaim(@TempDir Path dir) {
        HermesProfileProvisioner provisioner = provisionerAt(dir);
        provisioner.provision(PROFILE);
        ApiException failure = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down");
        dashboard.failOnDelete(() -> failure);

        assertThatThrownBy(() -> provisioner.deprovision(PROFILE)).isSameAs(failure);
        verify(tokens).revokeAllFor(PROFILE);
    }


    /**
     * key 파일을 쓰다 실패하면 그 파일까지 거둔다.
     *
     * <p>{@code write} 는 파일을 만든 뒤 내용을 쓰므로 내용 쓰기에서 실패하면 빈 파일이 남는다.
     * 남겨 두면 다음에 같은 이름으로 만들 때 그 파일에 걸려 그 이름을 영영 쓸 수 없다.
     */
    @Test
    @DisplayName("key 파일을 쓰다 실패하면 profile 과 그 파일을 함께 거둔다")
    void reclaimsProfileAndFileTogetherWhenKeyFileWriteFails(@TempDir Path dir) throws IOException {
        // 같은 이름의 key 파일이 이미 있으면 덮지 않고 실패한다. 남아 있던 파일을 흉내 낸 것이다.
        Files.writeString(dir.resolve(PROFILE), "앞서 실패해 남아 있던 key");

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROVISION_FAILED);
        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    /** 되돌리기가 하는 일이 이것이다. 막힌 이름을 풀어 같은 이름으로 다시 만들 수 있게 한다. */
    @Test
    @DisplayName("되돌린 뒤 같은 이름으로 다시 만들 수 있다")
    void canCreateAgainWithSameNameAfterRollback(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(PROFILE), "앞서 실패해 남아 있던 key");
        HermesProfileProvisioner provisioner = provisionerAt(dir);
        assertThatThrownBy(() -> provisioner.provision(PROFILE)).isInstanceOf(ApiException.class);

        provisioner.provision(PROFILE);

        assertThat(dir.resolve(PROFILE)).exists();
        assertThat(keyStoreAt(dir).resolve(PROFILE))
            .isEqualTo(dashboard.env(PROFILE).get("API_SERVER_KEY"))
            .isNotEqualTo("앞서 실패해 남아 있던 key");
    }


    /** 대시보드를 부르다 실패한 경우에도 같은 이름을 다시 쓸 수 있어야 한다. */
    @Test
    @DisplayName("대시보드가 실패해 되돌린 뒤에도 같은 이름으로 다시 만들 수 있다")
    void canCreateAgainWithSameNameAfterRollbackFromDashboardFailure(@TempDir Path dir) {
        dashboard.failOnPutEnv(() -> new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down"));
        HermesProfileProvisioner provisioner = provisionerAt(dir);
        assertThatThrownBy(() -> provisioner.provision(PROFILE)).isInstanceOf(ApiException.class);

        dashboard.stopFailing();
        provisioner.provision(PROFILE);

        assertThat(dir.resolve(PROFILE)).exists();
        assertThat(dashboard.env(PROFILE)).containsKey("API_SERVER_KEY");
    }


    /** 되돌리기 실패가 원래 원인을 가리면 무엇 때문에 만들지 못했는지 알 수 없게 된다. */
    @Test
    @DisplayName("되돌리기도 실패하면 원래 오류가 올라온다")
    void rethrowsOriginalErrorWhenRollbackAlsoFails(@TempDir Path dir) {
        ApiException original = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "dashboard is down");
        dashboard.failOnPutEnv(() -> original);
        dashboard.failOnDelete(() -> new ApiException(ErrorCode.HERMES_BUSY, "could not remove the profile"));

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isSameAs(original);
    }


    /**
     * 규칙에 맞지 않는 이름은 key 파일을 쓸 수도 지울 수도 없다.
     *
     * <p>key 파일을 거두는 데 실패해도 profile 은 거둔다. 앞의 실패로 뒤를 건너뛰면 거두지 못한 것이
     * 늘어난다. 하나라도 거두지 못했으므로 원래 오류가 그대로 올라온다.
     */
    @Test
    @DisplayName("key 파일을 거두지 못해도 profile 은 거둔다")
    void reclaimsProfileEvenIfKeyFileCannotBeReclaimed(@TempDir Path dir) {
        assertThatThrownBy(() -> provisionerAt(dir).provision("위로 올라가는 이름"))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(dashboard.deletedProfiles()).containsExactly("위로 올라가는 이름");
    }


    /** 발급과 폐기를 기억하는 토큰 대역으로 바꾼다. 돌려주는 집합은 폐기하지 않은 토큰 번호다. */
    private Set<Long> trackTokens() {
        AtomicLong issued = new AtomicLong();
        Set<Long> live = new HashSet<>();
        when(tokens.issue(anyString(), anyString())).thenAnswer(call -> {
            long id = issued.incrementAndGet();
            live.add(id);
            return new IssuedToken(new AgentTokenView(id, PROFILE, "label", Instant.EPOCH, null, null), RAW_TOKEN);
        });
        doAnswer(call -> live.remove(call.<Long>getArgument(0))).when(tokens).revokeIssued(anyLong());
        doAnswer(call -> {
            live.clear();
            return null;
        }).when(tokens).revokeAllFor(PROFILE);
        Set<Long> unconfirmed = new HashSet<>();
        doAnswer(call -> {
            live.remove(call.<Long>getArgument(0));
            return unconfirmed.add(call.getArgument(0));
        }).when(tokens).revokeUnconfirmed(anyLong());
        doAnswer(call -> {
            unconfirmed.clear();
            return null;
        }).when(tokens).settleUnconfirmed(PROFILE);
        when(tokens.hasUnconfirmedCreate(PROFILE)).thenAnswer(call -> !unconfirmed.isEmpty());
        when(tokens.hasLiveToken(PROFILE)).thenAnswer(call -> !live.isEmpty());
        return live;
    }


    private static ApiException timeout() {
        return new ApiException(ErrorCode.HERMES_UNAVAILABLE, "read timed out");
    }


    @Test
    @DisplayName("만들기가 제한 시간을 넘긴 뒤 Hermes 가 늦게 끝내도 profile 과 살아 있는 토큰이 남지 않는다")
    void removesProfileCreatedAfterTimeout(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        dashboard.failAfterCreate(HermesProfileProvisionerTest::timeout);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROVISION_FAILED);

        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(live).isEmpty();
        assertThat(dir.resolve(PROFILE)).doesNotExist();
    }


    @Test
    @DisplayName("시간 초과로 되돌린 뒤 같은 이름으로 다시 만들 수 있다")
    void canCreateAgainAfterTimeout(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        dashboard.failAfterCreate(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        dashboard.stopFailing();
        provisionerAt(dir).provision(PROFILE);

        assertThat(live).hasSize(1);
        assertThat(keyStoreAt(dir).resolve(PROFILE)).isEqualTo(dashboard.env(PROFILE).get("API_SERVER_KEY"));
    }


    @Test
    @DisplayName("시간 초과 뒤 지우기도 실패하면 원래 오류가 올라오고, 다음 시도가 남은 profile 을 거두고 만든다")
    void nextAttemptRemovesProfileLeftByFailedRollback(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        ApiException original = timeout();
        dashboard.failAfterCreate(() -> original);
        dashboard.failOnDelete(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isSameAs(original);
        assertThat(dashboard.deletedProfiles()).as("첫 시도는 거두지 못했다").isEmpty();
        assertThat(live).isEmpty();

        dashboard.stopFailing();
        provisionerAt(dir).provision(PROFILE);

        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(live).hasSize(1);
        assertThat(dir.resolve(PROFILE)).exists();
    }


    @Test
    @DisplayName("남은 profile 을 다음 시도에서도 거두지 못하면 이름이 이미 쓰인다고 알린다")
    void reportsNameTakenWhenAbandonedProfileCannotBeRemoved(@TempDir Path dir) {
        trackTokens();
        dashboard.failAfterCreate(HermesProfileProvisionerTest::timeout);
        dashboard.failOnDelete(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROFILE_EXISTS);
    }


    @Test
    @DisplayName("쓰이고 있는 profile 의 이름으로 만들다 거절돼도 시간을 넘겨도 그 profile 과 토큰과 key 파일은 그대로다")
    void neverRemovesProfileInUse(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        provisionerAt(dir).provision(PROFILE);
        String key = keyStoreAt(dir).resolve(PROFILE);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .isInstanceOf(ApiException.class)
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROFILE_EXISTS);
        dashboard.failOnCreate(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        assertThat(dashboard.deletedProfiles()).isEmpty();
        assertThat(live).containsExactly(1L);
        assertThat(keyStoreAt(dir).resolve(PROFILE)).isEqualTo(key);
    }


    @Test
    @DisplayName("토큰이 모두 폐기됐어도 key 파일이 있으면 만들기를 마친 profile 이라 지우지 않는다")
    void keepsProfileWithKeyFileEvenIfTokensAreRevoked(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        provisionerAt(dir).provision(PROFILE);
        live.clear();

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        assertThat(dashboard.deletedProfiles()).isEmpty();
        assertThat(dir.resolve(PROFILE)).exists();
    }


    @Test
    @DisplayName("Control Plane 이 만들지 않은 profile 은 거절 뒤 다시 시도하거나 만들기가 시간을 넘겨도 지우지 않는다")
    void neverRemovesProfileMadeByOthers(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        dashboard.seedProfile(PROFILE);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROFILE_EXISTS);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);
        dashboard.failOnCreate(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        assertThat(dashboard.deletedProfiles()).isEmpty();
        assertThat(live).isEmpty();
    }


    @Test
    @DisplayName("이름을 확인한 뒤 거절된 만들기는 기록을 남기지 않아 다음 시도가 그 이름의 profile 을 지우지 않는다")
    void refusedCreateLeavesNoRecordForNextAttempt(@TempDir Path dir) {
        trackTokens();
        dashboard.failOnCreate(StubHermesDashboardClient::nameTaken);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);
        dashboard.stopFailing();
        dashboard.seedProfile(PROFILE);

        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);

        assertThat(dashboard.deletedProfiles()).isEmpty();
    }


    @Test
    @DisplayName("env 를 쓰다 실패하고 profile 도 지우지 못하면, 다음 시도가 남은 profile 을 거두고 만든다")
    void nextAttemptRemovesProfileLeftByEnvFailure(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        dashboard.failOnPutEnv(HermesProfileProvisionerTest::timeout);
        dashboard.failOnDelete(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
        assertThat(live).isEmpty();
        dashboard.stopFailing();

        provisionerAt(dir).provision(PROFILE);

        assertThat(dashboard.deletedProfiles()).containsExactly(PROFILE);
        assertThat(live).containsExactly(2L);
        assertThat(dir.resolve(PROFILE)).exists();
    }


    @Test
    @DisplayName("끝내지 못한 만들기의 기록이 있어도 살아 있는 토큰이 있으면 쓰이는 profile 이라 지우지 않는다")
    void keepsRecordedProfileWithLiveToken(@TempDir Path dir) {
        Set<Long> live = trackTokens();
        leaveRecordedProfile(dir);
        live.add(99L);

        assertKeepsProfile(dir);
    }


    @Test
    @DisplayName("끝내지 못한 만들기의 기록이 있어도 key 파일이 있으면 쓰이는 profile 이라 지우지 않는다")
    void keepsRecordedProfileWithKeyFile(@TempDir Path dir) {
        trackTokens();
        leaveRecordedProfile(dir);
        keyStoreAt(dir).write(PROFILE, "key-in-use");

        assertKeepsProfile(dir);
    }


    /** 만들기가 시간을 넘기고 지우기도 실패해, 기록과 profile 이 함께 남은 상태로 둔다. */
    private void leaveRecordedProfile(Path dir) {
        dashboard.failAfterCreate(HermesProfileProvisionerTest::timeout);
        dashboard.failOnDelete(HermesProfileProvisionerTest::timeout);
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE)).isInstanceOf(ApiException.class);
        dashboard.stopFailing();
        assertThat(tokens.hasUnconfirmedCreate(PROFILE)).isTrue();
    }


    private void assertKeepsProfile(Path dir) {
        assertThatThrownBy(() -> provisionerAt(dir).provision(PROFILE))
            .extracting(thrown -> ((ApiException)thrown).code())
            .isEqualTo(ErrorCode.HERMES_PROFILE_EXISTS);
        assertThat(dashboard.deletedProfiles()).isEmpty();
    }
}
