package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginStart;
import com.bifos.assistant.hermes.application.port.HermesModelProviderLoginClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.dto.AiSubscription;
import com.bifos.assistant.subscription.application.dto.SubscriptionMethod;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.application.support.SubscriptionLocks;
import com.bifos.assistant.subscription.application.support.SubscriptionSecrets;
import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.domain.type.LoginState;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인한 사용자가 자기 구독의 연결을 시작하고 취소한다(ChatGPT 와 Grok 구독 연결 스펙 REQ2, REQ4, REQ5).
 *
 * <p>회사가 준 코드와 내부 값은 사용자 줄에 두고, 승인은 {@link SubscriptionLoginWaiter} 가 뒤에서 묻는다. 화면을 닫아도 이어진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionLoginService {

    private final ProviderCredentialService subscriptions;
    private final ProviderCredentialStore store;
    private final HermesModelProviderLoginClient hermes;
    private final OwnedTextCipher cipher;
    private final SubscriptionLocks locks;
    private final SubscriptionLoginWaiter waiter;
    private final Clock clock;


    /**
     * 연결을 시작한다. 이미 기다리면 회사에 다시 묻지 않고 같은 코드를 준다. 두 탭에서 함께 눌러도 회사에 가는 요청은 하나다.
     *
     * @throws ApiException {@code SUBSCRIPTION_NOT_OFFERED}. 켜지 않았거나 토큰을 붙여 넣는 구독일 때. {@code SUBSCRIPTION_REMOVING}. 연결을
     * 끊는 중일 때. {@code SUBSCRIPTION_TOKEN_UNSTORABLE}. 암호화할 수 없을 때. {@code HERMES_UNAVAILABLE}. 코드를 받지 못했을 때
     */
    public AiSubscription start(CurrentUser user, String provider) {
        subscriptions.requireOffered(provider, SubscriptionMethod.LOGIN);
        if (!cipher.enabled()) {
            throw new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_UNSTORABLE, "encryption is not configured");
        }
        return locks.with(user.id(), provider, () -> {
            ProviderCredentials current = store.read(user.id());
            Optional<PendingLogin> waiting = current.findLogin(provider)
                .filter(login -> login.waiting() && !login.expired(clock.instant()));
            if (waiting.isEmpty()) {
                if (current.find(provider).filter(credential -> credential.state() == CredentialState.REMOVING).isPresent()) {
                    throw removing();
                }
                PendingLogin login = ask(user.id(), provider);
                if (!store.putLogin(user.id(), login)) {
                    throw removing();
                }
                log.info("구독 연결의 승인을 기다린다 user={} provider={}", user.id(), provider);
                waiter.watch(user.id(), login);
            }
            return subscriptions.row(user, provider);
        });
    }


    /** 기다리는 연결을 취소하거나 끝난 상태의 글을 지운다. 취소한 뒤에 온 승인은 로그인 번호가 없어 저장하지 않는다. 없으면 아무것도 하지 않는다. */
    public void cancel(CurrentUser user, String provider) {
        store.removeLogin(user.id(), provider);
    }


    private PendingLogin ask(Long userId, String provider) {
        ModelProviderLoginStart started = hermes.start(provider);
        if (started.outcome() != ModelProviderLoginStart.Outcome.STARTED) {
            log.warn("구독 연결의 코드를 받지 못했다 user={} provider={} outcome={}", userId, provider, started.outcome());
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "the provider did not issue a login code");
        }
        String loginId = UUID.randomUUID().toString();
        SealedText sealed = SubscriptionSecrets.sealLogin(cipher, userId, provider, loginId, started.login())
            .orElseThrow(() -> new ApiException(ErrorCode.SUBSCRIPTION_TOKEN_UNSTORABLE, "the login cannot be sealed now"));
        return new PendingLogin(
            loginId, provider, LoginState.WAITING, sealed.keyId(), sealed.content(), started.userCode(), started.verificationUrl(),
            clock.instant().plusSeconds(started.expiresInSeconds()), started.intervalSeconds());
    }


    private static ApiException removing() {
        return new ApiException(ErrorCode.SUBSCRIPTION_REMOVING, "this subscription is being disconnected");
    }
}
