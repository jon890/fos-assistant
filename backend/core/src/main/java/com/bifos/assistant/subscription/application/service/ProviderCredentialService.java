package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.SecretPrefix;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.dto.AiSubscription;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인한 사용자가 자기 개인 구독 토큰을 넣고, 바꾸고, 지운다(Claude 구독 스펙 REQ2, REQ3).
 *
 * <p>토큰은 주인의 데이터 key 로 감싸 {@code app_user.provider_credentials} 에 둔다. 감쌀 수 없으면 저장하지 않는다. 원문은 로그와 응답,
 * 오류 메시지에 남기지 않는다. 서비스 이름과 안내 문구는 provider 선언에서 오고 이 클래스는 선언 id 로만 움직인다.
 *
 * <p>저장한 뒤에는 그 사용자의 비공개 에이전트 profile 에 바로 쓰고, 지우기는 「지우는 중」 으로 둔 뒤 도는 실행이 없는 틈에 profile 에서
 * 지운다({@link ProviderCredentialReflector}). 반영이 실패해도 저장은 그대로이고 맞추기 주기가 다시 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderCredentialService {

    private final ProviderCredentialStore store;
    private final ModelProviderDeclarations declarations;
    private final ModelSettingStore settings;
    private final OwnedTextCipher cipher;
    private final Clock clock;
    private final ProviderCredentialReflector reflector;


    /**
     * 화면에 보일 줄이다. 관리자가 켠 개인 구독 범주와, 꺼졌거나 선언이 사라졌어도 토큰이 남은 범주다. 둘 다 없으면 비었고 화면이 없다.
     */
    public List<AiSubscription> list(CurrentUser user) {
        ModelSetting setting = settings.read(user.groupId());
        ProviderCredentials stored = store.read(user.id());
        Map<String, AiSubscription> rows = new LinkedHashMap<>();
        for (ModelProviderDeclaration declaration : declarations.current().orElse(List.of())) {
            boolean offered = offered(setting, declaration);
            Optional<ProviderCredential> credential = stored.find(declaration.id());
            if (offered || credential.isPresent()) {
                ModelProviderDeclaration.Credential guide = declaration.credential();
                rows.put(declaration.id(), new AiSubscription(
                    declaration.id(),
                    declaration.categoryName(),
                    offered,
                    guide == null ? null : guide.howTo(),
                    guide == null ? List.of() : guide.notices(),
                    credential.map(ProviderCredentialService::summary).orElse(null)));
            }
        }
        List<AiSubscription> result = new ArrayList<>(rows.values());
        for (ProviderCredential credential : stored.items()) {
            if (!rows.containsKey(credential.provider())) {
                result.add(new AiSubscription(credential.provider(), null, false, null, List.of(), summary(credential)));
            }
        }
        return List.copyOf(result);
    }


    /**
     * 토큰을 넣거나 바꾼다. 값의 앞뒤 공백은 뗀다.
     *
     * @return 저장한 뒤의 그 줄
     */
    public AiSubscription save(CurrentUser user, String provider, String value) {
        if (declarations.current().isEmpty()) {
            throw new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_UNSTORABLE, "provider declarations are unreadable");
        }
        ModelProviderDeclaration declaration = declarations.find(provider)
            .filter(it -> it.credential() != null && offered(settings.read(user.groupId()), it))
            .orElseThrow(() -> new ApiException(ErrorCode.SUBSCRIPTION_NOT_OFFERED, "this subscription is not offered"));
        String token = value == null ? null : value.strip();
        if (!declaration.credential().accepts(token)) {
            throw new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_FORMAT, "the token does not match the declared format");
        }
        if (!cipher.enabled()) {
            throw new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_UNSTORABLE, "encryption is not configured");
        }
        SealedText sealed;
        try {
            sealed = cipher.seal(KeyOwner.user(user.id()), aad(user.id(), provider), token)
                .orElseThrow(() -> new IllegalStateException("encryption is off"));
        } catch (IllegalStateException ex) {
            log.warn("개인 구독 토큰을 감싸지 못해 저장하지 않는다 user={} provider={} kind={}", user.id(), provider, ex.getClass().getSimpleName());
            throw new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_UNSTORABLE, "the token cannot be sealed now");
        }
        ProviderCredential credential = ProviderCredential.saved(
            provider, sealed.keyId(), sealed.content(), SecretPrefix.of(token), clock.instant(), UUID.randomUUID().toString());
        store.put(user.id(), credential);
        log.info("개인 구독 토큰을 저장했다 user={} provider={} revision={}", user.id(), provider, credential.revision());
        reflect(user.id());
        return list(user).stream()
            .filter(row -> row.provider().equals(provider))
            .findFirst()
            .orElseThrow();
    }


    /**
     * 그 토큰을 「지우는 중」 으로 두고 암호문을 비운 뒤 profile 사본 지우기를 한 번 시도한다. 도는 실행이 있는 에이전트는 맞추기 주기가 뒤에 지우고,
     * 모두 지우면 항목이 사라진다. 관리자가 범주를 껐어도 지울 수 있다. 없으면 아무것도 하지 않는다.
     */
    public void remove(CurrentUser user, String provider) {
        store.markRemoving(user.id(), provider);
        log.info("개인 구독 토큰을 지우는 중으로 두었다 user={} provider={}", user.id(), provider);
        reflect(user.id());
    }


    /** 커밋한 뒤 트랜잭션 밖에서 반영한다. 실패해도 요청은 성공이고 맞추기 주기가 다시 한다. */
    private void reflect(Long userId) {
        try {
            reflector.reflectOwner(userId);
        } catch (RuntimeException ex) {
            log.warn("개인 구독 토큰을 profile 에 바로 반영하지 못했다 user={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }


    /** 암호문의 AAD 다. 다른 사용자나 다른 선언의 항목으로 옮긴 암호문은 풀리지 않는다. */
    static String aad(Long userId, String provider) {
        return "app_user.provider_credentials:" + userId + ":" + provider;
    }


    private static boolean offered(ModelSetting setting, ModelProviderDeclaration declaration) {
        ModelSetting.PersonalCategory category = setting.personal().get(declaration.id());
        return category != null && category.enabled() && declaration.credential() != null;
    }


    private static AiSubscription.Credential summary(ProviderCredential credential) {
        return new AiSubscription.Credential(credential.prefix(), credential.savedAt(), credential.state());
    }
}
