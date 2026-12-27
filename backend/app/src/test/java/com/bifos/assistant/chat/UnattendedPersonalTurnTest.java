package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 기본 범주가 Claude 인 사용자의 예약 turn 과 먼저 살펴보기 turn 이 가짜 Hermes 에 개인 구독 provider 로 제출되는지 본다. */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class UnattendedPersonalTurnTest {

    private static final Long GROUP_ID = 9_000_000_077L;
    private static final String CATEGORY = "personal-sub";
    private static final String PROVIDER = "personal-sub-provider";
    private static final String MODEL = "personal-model";

    @Autowired
    ChatService chat;

    @Autowired
    ProactiveCheckService checks;

    @Autowired
    ModelTierService modelTiers;

    @Autowired
    ModelSettingStore settingStore;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    ProviderCredentialStore credentialStore;

    @Autowired
    ModelProviderDeclarations declarations;

    @Autowired
    HermesModelClient modelClient;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesSkillClient skillClient;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    Clock clock;

    private CurrentUser member;
    private Agent agent;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "답", MODEL, null, TokenUsage.empty()));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser user = users.save(AppUser.of("unattended-" + suffix + "@example.com", "사용자A", GROUP_ID, UserRole.MEMBER));
        member = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "unattended-" + suffix;
        agent = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, member.id()));

        ModelProviderDeclaration declaration = new ModelProviderDeclaration(CATEGORY, "개인 구독", "개인 구독 이름", PROVIDER,
            List.of(new ModelProviderDeclaration.Model(MODEL, "Personal", List.of("low"))), List.of(), true,
            new ModelProviderDeclaration.Credential("^x$", 365, 30, "만드는 방법", List.of("안내")));
        doReturn(Optional.of(declaration)).when(declarations).find(CATEGORY);
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        // profile 의 기본 모델은 공용 provider 다. 개인 구독으로 두면 공용으로 돌아간 실행인지 구분할 수 없다.
        HermesModelCatalog catalog = new HermesModelCatalog("shared-provider", "shared-model",
            List.of(new HermesModelCatalog.Provider(PROVIDER, "개인 구독", List.of(MODEL), Map.of())));
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
        when(skillClient.list(anyString())).thenReturn(List.of(new HermesSkill("proactive-check", "살펴보기", true)));

        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(ModelTier.MEDIUM.ordinal(), new ModelSetting.Stop(ModelTier.MEDIUM, null, MODEL, "low"));
        settingStore.update(GROUP_ID,
            current -> current.withPersonal(CATEGORY, new ModelSetting.PersonalCategory(true, tiers)));
        credentialStore.put(member.id(),
            ProviderCredential.saved(CATEGORY, 1L, "sealed", "sk-a", Instant.now(clock), "r1"));
        modelTiers.saveUserDefault(member, new CategoryChoice(CATEGORY, ModelTier.MEDIUM));
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
        transactions.executeWithoutResult(status -> groupSettings.deleteById(new GroupSettingId(GROUP_ID, GroupSetting.MODEL)));
    }


    @Test
    @DisplayName("기본 범주가 개인 구독인 사용자의 예약 turn 은 개인 구독 provider 로 제출된다")
    void scheduledTurnUsesPersonalProvider() {
        Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

        chat.runScheduledTurn(member, conversation.id(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        });

        assertThat(stub().received()).first().extracting(HermesRunCommand::provider, HermesRunCommand::model)
            .containsExactly(PROVIDER, MODEL);
    }


    @Test
    @DisplayName("기본 범주가 개인 구독인 사용자의 먼저 살펴보기 turn 은 개인 구독 provider 로 제출된다")
    void proactiveCheckUsesPersonalProvider() throws InterruptedException {
        checks.start(member, agent.code(), CheckTrigger.MANUAL);
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));

        assertThat(stub().received()).first().extracting(HermesRunCommand::provider, HermesRunCommand::model)
            .containsExactly(PROVIDER, MODEL);
    }


    @Test
    @DisplayName("모델을 고른 적 없는 사용자의 예약 turn 과 먼저 살펴보기 turn 은 그룹 기본 범주의 provider 로 제출된다")
    void unchosenUserRunsOnGroupDefaultProvider() throws InterruptedException {
        neverChosenWithPersonalGroupDefault();
        Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

        chat.runScheduledTurn(member, conversation.id(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        });
        checks.start(member, agent.code(), CheckTrigger.MANUAL);
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));

        assertThat(stub().received()).hasSize(2).extracting(HermesRunCommand::provider, HermesRunCommand::model)
            .containsOnly(tuple(PROVIDER, MODEL));
    }


    @Test
    @DisplayName("고른 적 없는 사용자가 그룹 기본 범주의 대화에서 단계만 바꾸면 그 범주와 새 단계가 대화와 사용자 기본에 남는다")
    void changingOnlyTierKeepsGroupDefaultCategory() {
        List<ModelSetting.Stop> tiers = new ArrayList<>(settingStore.read(GROUP_ID).personal().get(CATEGORY).tiers());
        tiers.set(ModelTier.HIGH.ordinal(), new ModelSetting.Stop(ModelTier.HIGH, null, MODEL, "low"));
        settingStore.update(GROUP_ID, current -> current.withPersonal(CATEGORY, new ModelSetting.PersonalCategory(true, tiers)));
        // 새 화면은 지금 범주를 함께 보내고, 범주를 보내지 않는 본문도 지금 범주를 그대로 둔다
        for (String category : Arrays.asList(CATEGORY, null)) {
            neverChosenWithPersonalGroupDefault();
            Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

            chat.chooseModelTier(member, conversation.id(), ModelSelectionMode.TIER, ModelTier.HIGH, category);

            assertStored(conversation, CATEGORY, ModelTier.HIGH, ModelTier.HIGH);
        }
    }


    @Test
    @DisplayName("고른 적 없는 사용자가 그룹 기본 범주의 대화를 공용으로 바꾸면 공용의 채운 단계가 대화와 사용자 기본에 남고 다음 실행도 공용이다")
    void switchingToSharedLeavesGroupDefaultCategory() {
        HermesModelCatalog catalog = new HermesModelCatalog("shared-provider", "shared-model",
            List.of(new HermesModelCatalog.Provider(PROVIDER, "개인 구독", List.of(MODEL), Map.of()),
                new HermesModelCatalog.Provider("shared-provider", "공용", List.of("shared-fast"), Map.of())));
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        List<ModelSetting.Stop> shared = new ArrayList<>(ModelSetting.emptyTiers());
        shared.set(ModelTier.INSTANT.ordinal(), new ModelSetting.Stop(ModelTier.INSTANT, "shared-provider", "shared-fast", "low"));
        settingStore.update(GROUP_ID, current -> current.withTiers(shared, null));
        neverChosenWithPersonalGroupDefault();
        Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

        chat.chooseModelTier(member, conversation.id(), ModelSelectionMode.TIER, ModelTier.MEDIUM, "");

        assertStored(conversation, null, ModelTier.INSTANT, ModelTier.INSTANT);
        assertNextRunsUse("shared-provider", "shared-fast");
    }


    @Test
    @DisplayName("공용 단계가 모두 빈 그룹에서 공용으로 바꾼 사용자는 고른 적 없는 사용자로 돌아가지 않고 다음 대화와 사람 없는 실행도 공용이다")
    void choosingEmptySharedIsRemembered() {
        neverChosenWithPersonalGroupDefault();
        Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

        chat.chooseModelTier(member, conversation.id(), ModelSelectionMode.TIER, ModelTier.MEDIUM, "");

        assertStored(conversation, null, null, ModelTier.MEDIUM);
        assertNextRunsUse("shared-provider", "shared-model");
    }


    private void neverChosenWithPersonalGroupDefault() {
        transactions.executeWithoutResult(status -> users.updateModelDefault(member.id(), null, null, Instant.now(clock)));
        settingStore.update(GROUP_ID, current -> current.withGroupDefault(new CategoryChoice(CATEGORY, ModelTier.MEDIUM)));
    }


    private void assertStored(Conversation conversation, String category, ModelTier conversationTier, ModelTier userTier) {
        Conversation saved = conversations.findById(conversation.id()).orElseThrow();
        assertThat(saved.modelSelectionMode()).isEqualTo(ModelSelectionMode.TIER);
        assertThat(saved.modelCategory()).isEqualTo(category);
        assertThat(saved.modelTier()).isEqualTo(conversationTier);
        AppUser user = users.findById(member.id()).orElseThrow();
        assertThat(user.modelDefaultCategory()).isEqualTo(category);
        assertThat(user.modelDefaultTier()).isEqualTo(userTier.name());
    }


    /** 고르지 않은 다음 대화와 사람 없는 실행이 함께 도는 모델을 본다. */
    private void assertNextRunsUse(String provider, String model) {
        Conversation next = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));
        assertThat(modelTiers.resolve(member, next, agent).choice())
            .extracting(ModelChoice::provider, ModelChoice::model).containsExactly(provider, model);
        assertThat(modelTiers.resolveAutomatic(member, null, agent, null).choice())
            .extracting(ModelChoice::provider, ModelChoice::model).containsExactly(provider, model);
    }


    @Test
    @DisplayName("넣은 지 수명이 지난 토큰의 예약 turn 은 개인 구독 provider 가 아니라 공용 기본 모델로 제출된다")
    void scheduledTurnWithExpiredTokenIsNotSentToPersonalProvider() {
        credentialStore.put(member.id(), ProviderCredential.saved(
            CATEGORY, 1L, "sealed", "sk-a", Instant.now(clock).minus(Duration.ofDays(366)), "r2"));
        Conversation conversation = conversations.save(Conversation.startedForRoom(member.id(), "", agent.id(), clock.instant()));

        chat.runScheduledTurn(member, conversation.id(), null, "예약 작업", "오늘 할 일을 정리해 줘", null, event -> {
        });

        assertThat(stub().received()).first().extracting(HermesRunCommand::provider, HermesRunCommand::model)
            .containsExactly("shared-provider", "shared-model");
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
