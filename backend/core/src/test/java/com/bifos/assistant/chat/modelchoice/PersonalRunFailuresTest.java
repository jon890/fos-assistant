package com.bifos.assistant.chat.modelchoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures.UnavailableOutcome;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 쓸 수 없음의 대화 안내는 관리자에게 실제로 알렸는지, 고쳐 썼는지에 따라 문장을 고른다(Claude 구독 스펙 REQ7).
 *
 * <p>실패 글은 고정 Hermes 와 provider 플러그인에서 잰 글(hermes/docs/contract/upgrade.md 「보조 호출과 하위 에이전트의 provider」)이고,
 * 패턴과 안내는 저장소의 선언 파일 그대로다(rule-64).
 */
class PersonalRunFailuresTest {

    private static final Path DECLARATION = Path.of("..", "hermes", "model-providers", "claude-subscription", "provider.json");
    private static final String ISOLATED = "rejected your sign-in. Provider said: HTTP 401: This profile has no Claude login of its own, "
        + "and this Hermes install is set to isolate profile logins (isolate_profile_logins), so it may not use the login of the "
        + "profile this Hermes process was started for.";
    private static final String GENERIC = "⚠️ I couldn't connect to the AI model service, so this message wasn't processed. "
        + "Use /login to sign in again, or /model to pick a different model. If it keeps failing, run `hermes doctor` on the host.";

    private final PersonalCredentialFailures port = mock(PersonalCredentialFailures.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private PersonalRunFailures failures;
    private StartedModelExecution<Object> started;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws IOException {
        ModelProviderDeclaration declaration = repositoryDeclaration();
        ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
        when(declarations.find(declaration.id())).thenReturn(Optional.of(declaration));
        when(declarations.byHermesProvider(declaration.hermesProvider())).thenReturn(Optional.of(declaration));
        ObjectProvider<PersonalCredentialFailures> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        failures = new PersonalRunFailures(declarations, provider, new ServiceTimeProperties("Asia/Seoul"), publisher);
        started = new StartedModelExecution<>(
            new ResolvedModelTier(ModelChoice.of(declaration.hermesProvider(), "sonnet", null), ModelTier.MEDIUM, declaration.id()),
            new Object(), "rev-1");
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        NOTIFIED | Claude 구독을 지금 쓸 수 없어요. 관리자에게 알렸어요.
        REPAIRED | Claude 구독을 지금 쓸 수 없어요. 설정을 다시 맞췄으니 한 번 더 보내 주세요.
        NONE     | Claude 구독을 지금 쓸 수 없어요.
        """)
    @DisplayName("로그인 격리 글의 안내는 port 가 실제로 한 일에 따라 고르고, 알리지 않았으면 알렸다고 쓰지 않는다")
    void isolatedLoginNoticeFollowsOutcome(UnavailableOutcome outcome, String notice) {
        when(port.unavailable(anyLong(), anyString())).thenReturn(outcome);

        assertThat(failures.handle(started, 7L, 31L, failed(ISOLATED))).contains(notice);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        NOTIFIED | Claude 구독을 지금 쓸 수 없어요. 관리자에게 알렸어요.
        NONE     | Claude 구독을 지금 쓸 수 없어요.
        """)
    @DisplayName("옛 선언의 안내가 이미 알렸다고 끝나도 결과에 따라 한 번만 붙이거나 뗀다")
    void oldDeclarationNoticeIsNotDoubled(UnavailableOutcome outcome, String notice) {
        ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
        ModelProviderDeclaration old = new ModelProviderDeclaration("claude-subscription", "Claude", "Claude 구독", "claude-provider",
            List.of(new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low"))), List.of(), true, null, null,
            List.of(new ModelProviderDeclaration.Failure(ModelProviderDeclaration.FailureKind.UNAVAILABLE,
                "couldn't connect to the AI model service|isolate_profile_logins", "Claude 구독을 지금 쓸 수 없어요. 관리자에게 알렸어요.")));
        when(declarations.find(old.id())).thenReturn(Optional.of(old));
        @SuppressWarnings("unchecked")
        ObjectProvider<PersonalCredentialFailures> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        when(port.unavailable(anyLong(), anyString())).thenReturn(outcome);

        assertThat(new PersonalRunFailures(declarations, provider, new ServiceTimeProperties("Asia/Seoul"), publisher)
            .handle(started, 7L, 31L, failed(ISOLATED))).contains(notice);
    }


    @Test
    @DisplayName("port 가 실패하면 알렸다고 쓰지 않는다")
    void portFailureDoesNotClaimNotice() {
        when(port.unavailable(anyLong(), anyString())).thenThrow(new IllegalStateException("boom"));

        assertThat(failures.handle(started, 7L, 31L, failed(ISOLATED))).contains("Claude 구독을 지금 쓸 수 없어요.");
    }


    @Test
    @DisplayName("원인을 가리지 못한 Hermes 공통 글은 다시 쓰거나 관리자에게 알리지 않고 안내만 한다")
    void genericConnectFailureOnlyGuides() {
        assertThat(failures.handle(started, 7L, 31L, failed(GENERIC)))
            .contains("Claude 구독에 연결하지 못했어요. 잠시 뒤 다시 보내 보고, 계속되면 관리자에게 알려 주세요.");

        verify(port, never()).unavailable(any(), any());
        verify(port, never()).authFailed(any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        QUOTA | HTTP 429: too many requests
        AUTH  | HTTP 401: Invalid bearer token
        """)
    @DisplayName("범주 없이 구독 provider 로 돈 실행의 실패는 나눈 종류만 알리고, 안내와 토큰 표시는 하지 않는다")
    void pinnedRunAnnouncesOnlyTheKind(ModelProviderDeclaration.FailureKind kind, String text) {
        ModelChoice choice = started.model().choice();
        StartedModelExecution<Object> pinned = new StartedModelExecution<>(new ResolvedModelTier(choice, null), new Object());

        assertThat(failures.handle(pinned, 7L, 31L, failed(text))).isEmpty();

        verify(publisher).publishEvent(new PinnedRunFailed(31L, kind));
        verify(port, never()).unavailable(any(), any());
        verify(port, never()).authFailed(any(), any(), any());
    }


    @Test
    @DisplayName("범주가 있는 사람의 실행은 전처럼 안내와 토큰 표시만 하고 종류를 알리지 않는다")
    void categoryRunDoesNotAnnounce() {
        assertThat(failures.handle(started, 7L, 31L, failed("HTTP 401: Invalid bearer token"))).isPresent();

        verify(port).authFailed(7L, started.model().category(), "rev-1");
        verify(publisher, never()).publishEvent(any(Object.class));
    }


    @Test
    @DisplayName("선언이 없는 공용 provider 의 실패는 안내도 종류 알림도 하지 않는다")
    void sharedProviderIsIgnored() {
        StartedModelExecution<Object> shared = new StartedModelExecution<>(
            new ResolvedModelTier(ModelChoice.of("openai-codex", "frontier", null), ModelTier.MEDIUM), new Object());

        assertThat(failures.handle(shared, 7L, 31L, failed("HTTP 429: too many requests"))).isEmpty();

        verify(publisher, never()).publishEvent(any(Object.class));
    }


    private static RunResult failed(String output) {
        return new RunResult("run-1", "sess-1", RunOutcome.FAILED, "failed", output, "sonnet", null, null,
            TokenUsage.empty(), null, null, false, false);
    }


    private static ModelProviderDeclaration repositoryDeclaration() throws IOException {
        JsonNode root = JsonMapper.builder().build().readTree(Files.readString(DECLARATION));
        List<ModelProviderDeclaration.Failure> list = new ArrayList<>();
        for (JsonNode failure : root.get("failures")) {
            list.add(new ModelProviderDeclaration.Failure(
                ModelProviderDeclaration.FailureKind.valueOf(failure.get("kind").asText()),
                failure.get("pattern").asText(), failure.get("notice").asText()));
        }
        return new ModelProviderDeclaration(root.get("id").asText(), root.get("categoryName").asText(),
            root.get("providerLabel").asText(), root.get("hermesProvider").asText(),
            List.of(new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low"))), List.of(), true, null, null, list);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        없는 모델 | HTTP 404: Incomplete upstream response (first upstream attempt: status 404, capture incomplete, native retries denied: 4, upstream said: model: claude-sonnet-9-9): API Error: 400 HERMES_MODEL_ADMISSION_CONSUMED (request_id=req_1)
        Claude Code 가 직접 낸 글 | Native API error: There's an issue with the selected model (claude-sonnet-9-9). It may not exist or you may not have access to it.
        낮은 버전 | Native API error: API Error: 400 Claude Code 2.1.219 does not support this model; version 2.1.255 or newer is required.
        """)
    @DisplayName("거절된 모델은 관리자에게 알려 달라고 안내하고, port 에 모델 이름과 단계를 넘기며, 토큰을 의심하지 않는다")
    void rejectedModelAsksToTellAdmin(String name, String provider) {
        String notice = "이 모델을 지금 쓸 수 없어요. 관리자에게 알려 주세요.";
        ModelProviderDeclaration declaration = new ModelProviderDeclaration("claude-subscription", "Claude", "Claude 구독", "claude-provider",
            List.of(), List.of(), true, null, null, List.of(new ModelProviderDeclaration.Failure(
                ModelProviderDeclaration.FailureKind.MODEL_REJECTED,
                "first upstream attempt: status 404[^)]*upstream said: model:|There's an issue with the selected model|does not support this model", notice)));
        ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
        when(declarations.find(declaration.id())).thenReturn(Optional.of(declaration));
        @SuppressWarnings("unchecked")
        ObjectProvider<PersonalCredentialFailures> actions = mock(ObjectProvider.class);
        when(actions.getIfAvailable()).thenReturn(port);
        // 첫 글은 실제 Claude, 나머지는 가짜 Claude Code 로 잰 글이다(hermes/docs/contract/upgrade.md)
        String output = "Claude Code (subscription) didn't answer after 3 attempts — it looks temporarily unavailable. "
            + "Wait a minute and send /retry, or switch models with /model.\n\nProvider said: " + provider;

        assertThat(new PersonalRunFailures(declarations, actions, new ServiceTimeProperties("Asia/Seoul"), publisher)
            .handle(started, 7L, 31L, failed(output))).contains(notice);

        verify(port).modelRejected(7L, "claude-subscription", "sonnet", ModelTier.MEDIUM);
        verifyNoMoreInteractions(port);
    }
}
