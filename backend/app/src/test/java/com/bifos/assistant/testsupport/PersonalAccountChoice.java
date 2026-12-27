package com.bifos.assistant.testsupport;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공용과 자기 구독을 모두 쓸 수 있는 사용자를 만들고, 대화가 고른 계정을 바꾼다. 두 계정 모두 {@link ModelTier#MEDIUM} 하나만 채운다.
 */
public final class PersonalAccountChoice {

    public static final String CATEGORY = "personal-sub";
    public static final String PERSONAL_PROVIDER = "personal-sub-provider";
    public static final String SHARED_PROVIDER = "shared-provider";
    private static final String PERSONAL_MODEL = "personal-model";
    private static final String SHARED_MODEL = "shared-model";

    private final ApplicationContext context;
    private final CurrentUser user;
    private final TransactionTemplate transactions;


    public PersonalAccountChoice(ApplicationContext context, CurrentUser user, Agent... agents) {
        this.context = context;
        this.user = user;
        this.transactions = context.getBean(TransactionTemplate.class);
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(CATEGORY, "개인 구독", "개인 구독 이름", PERSONAL_PROVIDER,
            List.of(new ModelProviderDeclaration.Model(PERSONAL_MODEL, "Personal", List.of())), List.of(), true,
            new ModelProviderDeclaration.Credential("^x$", 365, 30, "만드는 방법", List.of("안내")));
        ModelProviderDeclarations declarations = context.getBean(ModelProviderDeclarations.class);
        doReturn(Optional.of(declaration)).when(declarations).find(CATEGORY);
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        HermesModelCatalog catalog = new HermesModelCatalog(SHARED_PROVIDER, SHARED_MODEL, List.of(
            new HermesModelCatalog.Provider(PERSONAL_PROVIDER, "개인 구독", List.of(PERSONAL_MODEL), Map.of()),
            new HermesModelCatalog.Provider(SHARED_PROVIDER, "공용", List.of(SHARED_MODEL), Map.of())));
        HermesModelClient client = context.getBean(HermesModelClient.class);
        when(client.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(client.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        for (Agent agent : agents) {
            context.getBean(ModelOptionsService.class).invalidate(agent);
        }
        ModelSettingStore settings = context.getBean(ModelSettingStore.class);
        ConversationTierChoice.define(settings, user.groupId(), ModelTier.MEDIUM, ModelChoice.of(SHARED_PROVIDER, SHARED_MODEL, null));
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(ModelTier.MEDIUM.ordinal(), new ModelSetting.Stop(ModelTier.MEDIUM, null, PERSONAL_MODEL, null));
        settings.update(user.groupId(), current -> current.withPersonal(CATEGORY, new ModelSetting.PersonalCategory(true, tiers)));
        context.getBean(ProviderCredentialStore.class).put(user.id(),
            ProviderCredential.saved(CATEGORY, 1L, "sealed", "sk-a", Instant.now(), "r1"));
    }


    public static String providerOf(boolean personal) {
        return personal ? PERSONAL_PROVIDER : SHARED_PROVIDER;
    }


    /** 대화가 자기 구독이나 공용을 고르게 한다. */
    public void choose(Long conversationId, boolean personal) {
        ConversationRepository conversations = context.getBean(ConversationRepository.class);
        Integer changed = transactions.execute(status -> conversations.chooseModelIfActive(
            conversationId, user.id(), ModelSelectionMode.TIER, ModelTier.MEDIUM, personal ? CATEGORY : null));
        if (changed == null || changed != 1) {
            throw new IllegalStateException("conversation " + conversationId + " was not changed");
        }
    }


    /** 이 사용자의 구독 토큰을 지우는 중으로 바꾼다. */
    public void removeSubscription() {
        context.getBean(ProviderCredentialStore.class).markRemoving(user.id(), CATEGORY);
    }


    /** Hermes 의 모델 목록을 읽지 못하게 하고 들고 있던 목록도 버린다. */
    public void failCatalog(Agent... agents) {
        HermesModelClient client = context.getBean(HermesModelClient.class);
        ApiException failure = new ApiException(ErrorCode.HERMES_UNAVAILABLE, "model catalog unavailable");
        when(client.readCatalog(anyString(), anyString())).thenThrow(failure);
        when(client.readCatalog(anyString(), anyString(), anyBoolean())).thenThrow(failure);
        for (Agent agent : agents) {
            context.getBean(ModelOptionsService.class).invalidate(agent);
        }
    }


    public void clear() {
        ConversationTierChoice.clear(context.getBean(InstallationSettingRepository.class), transactions, user.groupId());
    }
}
