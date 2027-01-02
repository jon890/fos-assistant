package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginPoll;
import com.bifos.assistant.hermes.application.dto.ModelProviderVerification;
import com.bifos.assistant.hermes.application.port.HermesModelProviderLoginClient;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.application.support.SubscriptionSecrets;
import com.bifos.assistant.subscription.config.SubscriptionProperties;
import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.type.LoginState;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 기다리는 로그인마다 회사에 승인을 묻고, 승인되면 구독을 확인한 뒤 저장한다(ChatGPT 와 Grok 구독 연결 설계 「로그인의 흐름」).
 *
 * <p>기다리는 상태는 사용자 줄에만 있다. 물을 때마다 다시 읽어, 취소했거나 새로 시작한 로그인이면 멈춘다. Control Plane 이 다시 뜨면 남은 줄을 읽어
 * 이어서 묻는다. 토큰과 회사의 내부 값은 로그에 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubscriptionLoginWaiter {

    /** 회사가 더 천천히 물으라고 할 때마다 늘리는 간격이다. 기기 로그인의 표준(RFC 8628)이 정한 값이다. */
    private static final int SLOW_DOWN_SECONDS = 5;

    private final ProviderCredentialStore store;
    private final ProviderCredentialRepository credentialRows;
    private final HermesModelProviderLoginClient hermes;
    private final ModelProviderDeclarations declarations;
    private final ModelSettingStore settings;
    private final OwnedTextCipher cipher;
    private final ProviderCredentialReflector reflector;
    private final BackgroundTasks backgroundTasks;
    private final SubscriptionProperties properties;
    private final Clock clock;

    /** 지금 기다리는 로그인의 번호다. 같은 로그인을 둘이 물으면 한쪽이 승인을 받은 뒤 다른 쪽이 이미 쓴 코드의 거절로 그 연결을 끝낸다. */
    private final Set<String> watching = ConcurrentHashMap.newKeySet();


    /** 기동할 때 기다리던 로그인을 이어서 묻는다. 검사에서는 설정으로 끄고 {@link #resumeAll} 을 직접 부른다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (properties.reconcileOnStart()) {
            backgroundTasks.start("subscription-login-resume", this::resumeAll);
        }
    }


    public void resumeAll() {
        for (Long userId : credentialRows.findUserIdsWithCredentials()) {
            try {
                store.read(userId).logins().stream().filter(PendingLogin::waiting).forEach(login -> watch(userId, login));
            } catch (RuntimeException ex) {
                log.warn("기다리던 구독 연결을 이어 가지 못했다 user={} kind={}", userId, ex.getClass().getSimpleName());
            }
        }
    }


    /** 그 로그인이 끝날 때까지 뒤에서 묻는다. 이미 묻고 있으면 더 띄우지 않는다. 기동 직후에는 이어 묻기와 새로 누른 연결이 겹칠 수 있다. */
    void watch(Long userId, PendingLogin login) {
        if (!watching.add(login.loginId())) {
            return;
        }
        backgroundTasks.start("subscription-login-" + userId + "-" + login.provider(), () -> {
            try {
                Optional<Duration> next = Optional.of(Duration.ofSeconds(login.intervalSeconds()));
                while (next.isPresent() && pause(next.get())) {
                    next = askSafely(userId, login);
                }
            } finally {
                watching.remove(login.loginId());
            }
        });
    }


    /** 한 번의 실패가 기다리기를 끝내지 않게 한다. 코드의 시간이 지난 뒤에도 실패하면 멈추고, 남은 줄은 다음 기동이 마무리한다. */
    private Optional<Duration> askSafely(Long userId, PendingLogin login) {
        try {
            return ask(userId, login.provider(), login.loginId());
        } catch (RuntimeException ex) {
            log.warn("구독 연결의 승인을 확인하지 못했다 user={} provider={} kind={}", userId, login.provider(), ex.getClass().getSimpleName());
            return login.expired(clock.instant()) ? Optional.empty() : Optional.of(Duration.ofSeconds(login.intervalSeconds()));
        }
    }


    /**
     * 회사에 한 번 묻고 답대로 처리한다.
     *
     * @return 다음에 물을 때까지의 간격. 더 물을 일이 없으면 비어 있다
     */
    public Optional<Duration> ask(Long userId, String provider, String loginId) {
        Optional<PendingLogin> found = store.read(userId).findLogin(provider)
            .filter(it -> it.waiting() && it.loginId().equals(loginId));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        PendingLogin login = found.get();
        if (login.expired(clock.instant())) {
            return end(userId, login, LoginState.EXPIRED);
        }
        ModelSetting.PersonalCategory category = settings.read().personal().get(provider);
        if (category == null || !category.enabled()) {
            store.removeWaitingLogin(userId, provider, loginId);
            log.info("관리자가 끈 구독이라 기다리던 연결을 지웠다 user={} provider={}", userId, provider);
            return Optional.empty();
        }
        Duration interval = Duration.ofSeconds(login.intervalSeconds());
        Optional<ModelProviderDeclaration> declaration = declarations.find(provider);
        if (declaration.isEmpty() || declaration.get().credential() == null) {
            // Hermes 가 다시 뜨는 동안 선언을 읽지 못할 수 있다. 승인을 받고 저장하지 못하는 일이 없게 묻지 않고 기다린다
            return Optional.of(interval);
        }
        Optional<String> secret = SubscriptionSecrets.openLogin(cipher, userId, login);
        if (secret.isEmpty()) {
            return end(userId, login, LoginState.FAILED);
        }
        ModelProviderLoginPoll answer = hermes.poll(provider, secret.get());
        return switch (answer.outcome()) {
            case PENDING, UNAVAILABLE -> Optional.of(interval);
            case SLOW_DOWN -> {
                int slower = login.intervalSeconds() + SLOW_DOWN_SECONDS;
                yield store.slowLogin(userId, provider, loginId, slower) ? Optional.of(Duration.ofSeconds(slower)) : Optional.empty();
            }
            case DENIED -> end(userId, login, LoginState.DENIED);
            case EXPIRED -> end(userId, login, LoginState.EXPIRED);
            case FAILED -> end(userId, login, LoginState.FAILED);
            case APPROVED -> connect(userId, login, declaration.get().credential(), lowestModel(category), answer);
        };
    }


    /** 승인된 토큰을 확인하고 저장한다. 어느 거절에서도 받은 토큰을 버리고 앞 연결을 그대로 둔다. */
    private Optional<Duration> connect(
        Long userId, PendingLogin login, ModelProviderDeclaration.Credential format, String model, ModelProviderLoginPoll approved) {
        // 확인에 걸린 시간만큼 만료를 늦게 세지 않도록 토큰을 받은 때부터 센다
        Instant receivedAt = clock.instant();
        String provider = login.provider();
        if (!format.accepts(approved.accessToken())) {
            log.warn("받은 구독 토큰이 선언의 형식과 달라 버린다 user={} provider={}", userId, provider);
            return end(userId, login, LoginState.FAILED);
        }
        Optional<LoginState> refused = refusal(userId, provider, approved.accessToken(), model);
        if (refused.isPresent()) {
            return end(userId, login, refused.get());
        }
        Optional<SealedText> sealed = SubscriptionSecrets.sealTokens(cipher, userId, provider, approved.accessToken(), approved.refreshToken());
        if (sealed.isEmpty()) {
            return end(userId, login, LoginState.FAILED);
        }
        ProviderCredential credential = ProviderCredential.connected(
            provider, sealed.get().keyId(), sealed.get().content(), receivedAt, UUID.randomUUID().toString(),
            approved.expiresInSeconds() == null ? null : receivedAt.plusSeconds(approved.expiresInSeconds()));
        if (!store.completeLogin(userId, login.loginId(), credential)) {
            log.info("그사이 취소한 구독 연결이라 받은 토큰을 버린다 user={} provider={}", userId, provider);
            return Optional.empty();
        }
        log.info("구독을 연결했다 user={} provider={} revision={}", userId, provider, credential.revision());
        try {
            reflector.reflectOwner(userId);
        } catch (RuntimeException ex) {
            // 저장은 끝났고 맞추기 주기가 다시 쓴다
            log.warn("연결한 구독을 profile 에 바로 반영하지 못했다 user={} kind={}", userId, ex.getClass().getSimpleName());
        }
        return Optional.empty();
    }


    /**
     * 짧은 모델 요청으로 그 구독을 쓸 수 있는지 본다. 토큰이 거절되면 잠시 뒤 한 번 더 확인한다.
     *
     * @return 저장하지 않을 까닭. 저장해도 되면 비어 있다
     */
    private Optional<LoginState> refusal(Long userId, String provider, String accessToken, String model) {
        ModelProviderVerification first = verify(provider, accessToken, model);
        log.info("승인 직후 구독 확인의 답 user={} provider={} first={}", userId, provider, first);
        return switch (first) {
            // 장애와 모델 거절은 토큰이 틀렸다는 뜻이 아니다. 실제 실행의 실패 글이 까닭을 보인다
            case SUCCESS, QUOTA, MODEL_REJECTED, UNAVAILABLE -> Optional.empty();
            case UNSUPPORTED -> Optional.of(LoginState.UNSUPPORTED);
            case AUTH -> secondRefusal(userId, provider, accessToken, model);
        };
    }


    /** 토큰이 한 번 거절된 뒤의 확인이다. 토큰이 맞다는 근거가 있는 답에서만 저장하므로 장애도 실패로 본다. */
    private Optional<LoginState> secondRefusal(Long userId, String provider, String accessToken, String model) {
        pause(properties.verifyRetryDelay());
        ModelProviderVerification second = verify(provider, accessToken, model);
        log.info("승인 직후 구독 확인의 답 user={} provider={} second={}", userId, provider, second);
        return switch (second) {
            case SUCCESS, QUOTA, MODEL_REJECTED -> Optional.empty();
            case UNSUPPORTED -> Optional.of(LoginState.UNSUPPORTED);
            case AUTH, UNAVAILABLE -> Optional.of(LoginState.FAILED);
        };
    }


    private ModelProviderVerification verify(String provider, String accessToken, String model) {
        try {
            return hermes.verify(provider, accessToken, model);
        } catch (RuntimeException ex) {
            log.warn("구독 확인을 부르지 못했다 provider={} kind={}", provider, ex.getClass().getSimpleName());
            return ModelProviderVerification.UNAVAILABLE;
        }
    }


    private Optional<Duration> end(Long userId, PendingLogin login, LoginState reason) {
        if (store.endLogin(userId, login.provider(), login.loginId(), reason)) {
            log.info("구독 연결이 끝났다 user={} provider={} state={}", userId, login.provider(), reason);
        }
        return Optional.empty();
    }


    /** 관리자가 정한 단계 가운데 가장 낮은 단계의 모델이다. 켠 범주에는 채운 단계가 하나는 있다. */
    private static String lowestModel(ModelSetting.PersonalCategory category) {
        return category.tiers().stream().map(ModelSetting.Stop::model).filter(Objects::nonNull).findFirst().orElseThrow();
    }


    /** @return 끝까지 기다렸는가. 거짓이면 서버가 멈추는 중이다 */
    private static boolean pause(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
