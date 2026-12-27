package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 한 대화에서 개인 구독 범주를 쓸 수 있는지 판정한다(Claude 구독 설계 「범주를 쓸 수 있는 조건」).
 *
 * <p>단계 목록 응답, 범주 고르기, 실행 해석이 모두 이 판정을 부른다. 공용 범주는 늘 쓸 수 있어 판정하지 않는다. 판정은
 * provider 이름을 모르고 선언 id 와 선언이 준 Hermes provider 이름으로만 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelCategoryAvailability {

    private final ModelProviderDeclarations declarations;
    private final ModelOptionsService modelOptions;
    private final ObjectProvider<PersonalCredentials> credentials;


    /**
     * 요청자가 그 에이전트의 대화에서 그 개인 구독 범주를 쓸 수 있는지 판정한다.
     *
     * <p>관리자 설정, 선언, 에이전트의 공개 범위와 주인, 토큰 항목, profile 의 모델 목록 차례로 본다. 앞의 것이 막으면 뒤는 보지
     * 않는다. 모델 목록은 {@link ModelOptionsService} 가 들고 있는 것을 읽는다.
     *
     * @param setting 부르는 쪽이 읽은 그룹 설정. 한 요청 안에서 같은 설정으로 판정하게 받는다
     */
    public CategoryUse judge(CurrentUser user, Agent agent, ModelSetting setting, String category) {
        ModelSetting.PersonalCategory stored = setting.personal().get(category);
        if (stored == null || !stored.enabled() || !stored.hasFilledTier()) {
            return CategoryUse.NOT_OFFERED;
        }
        Optional<List<ModelProviderDeclaration>> known = declarations.current();
        if (known.isEmpty()) {
            return CategoryUse.UNREADABLE;
        }
        Optional<ModelProviderDeclaration> declaration = known.get().stream()
            .filter(it -> it.id().equals(category))
            .findFirst();
        if (declaration.isEmpty() || !ownedPrivately(user, agent)) {
            return CategoryUse.NOT_OFFERED;
        }
        PersonalCredentials reader = credentials.getIfAvailable();
        if (reader == null || !reader.usable(user.id(), category)) {
            return CategoryUse.NO_CREDENTIAL;
        }
        return authenticated(agent, declaration.get().hermesProvider())
            ? CategoryUse.USABLE
            : CategoryUse.NOT_AUTHENTICATED;
    }


    /** 요청자의 비공개 에이전트인가. 개인 구독 토큰은 이런 에이전트에서만 쓴다. */
    public boolean ownedPrivately(CurrentUser user, Agent agent) {
        return agent.visibility() == AgentVisibility.PRIVATE && Objects.equals(agent.ownerUserId(), user.id());
    }


    /** 그 사용자의 그 범주 토큰이 거절됐거나 만료됐는가. {@link #judge} 는 그런 토큰도 쓸 수 있다고 보므로 사람 없는 실행이 따로 본다. */
    public boolean rejectedOrExpired(CurrentUser user, String category) {
        PersonalCredentials reader = credentials.getIfAvailable();
        if (reader == null) {
            return false;
        }
        OptionalInt lifetimeDays = declaration(category)
            .map(ModelProviderDeclaration::credential)
            .map(credential -> OptionalInt.of(credential.lifetimeDays()))
            .orElse(OptionalInt.empty());
        return reader.rejectedOrExpired(user.id(), category, lifetimeDays);
    }


    /** 그 선언이다. 선언을 읽지 못했거나 그 id 가 없으면 비어 있다. */
    public Optional<ModelProviderDeclaration> declaration(String category) {
        return declarations.find(category);
    }


    /** 선언을 한 번이라도 읽었는가. */
    public boolean readable() {
        return declarations.current().isPresent();
    }


    /** 그 Hermes provider 를 쓰는 선언의 id 다. 공용 provider 이거나 선언을 읽지 못했으면 비어 있다. */
    public Optional<String> categoryOfProvider(String provider) {
        if (provider == null) {
            return Optional.empty();
        }
        return declarations.current()
            .flatMap(list -> list.stream().filter(it -> provider.equals(it.hermesProvider())).findFirst())
            .map(ModelProviderDeclaration::id);
    }


    /** 이 profile 에 토큰 사본이 남을 수 있는 provider 다. 그룹 설정의 켜짐과 토큰 상태에 관계없이 본다. */
    Set<String> tokenReaders(Agent agent) {
        if (agent.runtime() != RuntimeKind.HERMES || agent.visibility() != AgentVisibility.PRIVATE || agent.ownerUserId() == null) {
            return Set.of();
        }
        PersonalCredentials reader = credentials.getIfAvailable();
        if (reader == null) {
            return Set.of();
        }
        List<ModelProviderDeclaration> known = declarations.current().orElseGet(() -> {
            if (reader.containsAny(agent.ownerUserId())) {
                throw new ApiException(ErrorCode.MODEL_PROVIDER_UNREADABLE, "cannot check which providers can read the stored credential");
            }
            return List.of();
        });
        return known.stream()
            .filter(declaration -> reader.contains(agent.ownerUserId(), declaration.id()))
            .flatMap(declaration -> declaration.tokenReaders().stream())
            .collect(Collectors.toUnmodifiableSet());
    }


    /** 그 profile 의 모델 목록에 그 provider 가 있는가. Hermes 목록은 인증된 provider 만 담는다. 읽지 못하면 거짓이다. */
    private boolean authenticated(Agent agent, String provider) {
        try {
            return modelOptions.unfilteredForAgent(agent).providers().stream()
                .anyMatch(row -> row.slug().equals(provider));
        } catch (RuntimeException ex) {
            log.warn("모델 목록을 읽지 못해 개인 구독 provider 를 인증되지 않은 것으로 본다 profile={} kind={}",
                agent.hermesProfile(), ex.getClass().getSimpleName());
            return false;
        }
    }
}
