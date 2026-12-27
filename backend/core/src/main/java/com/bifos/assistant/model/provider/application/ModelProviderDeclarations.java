package com.bifos.assistant.model.provider.application;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 대시보드 plugin 이 낸 provider 선언 목록을 들고 있다(Claude 구독 설계 「provider 선언」).
 *
 * <p>읽을 때 마지막으로 물은 지 30초가 지났으면 다시 묻는다. 묻지 못하면 마지막으로 읽은 목록을 계속 쓴다. 대시보드가
 * 잠깐 내려가도 개인 구독 범주가 사라지지 않게 하려는 것이다. Control Plane 이 뜬 뒤 한 번도 읽지 못했으면 비어 있다.
 * 「선언 없음」 과 「읽지 못함」 을 부르는 쪽이 구분한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelProviderDeclarations {

    static final Duration REFRESH_INTERVAL = Duration.ofSeconds(30);

    private final HermesModelProviderClient client;
    private final Clock clock;

    private volatile List<ModelProviderDeclaration> known;

    private Instant askedAt;


    /** 선언 목록이다. 한 번도 읽지 못했으면 비어 있다. */
    public synchronized Optional<List<ModelProviderDeclaration>> current() {
        Instant now = clock.instant();
        if (askedAt == null || !now.isBefore(askedAt.plus(REFRESH_INTERVAL))) {
            askedAt = now;
            try {
                known = client.listProviders();
            } catch (RuntimeException ex) {
                log.warn("provider 선언을 읽지 못해 {} 쓴다 kind={}",
                    known == null ? "선언 없이" : "마지막 목록을", ex.getClass().getSimpleName());
            }
        }
        return Optional.ofNullable(known);
    }


    public Optional<ModelProviderDeclaration> find(String id) {
        return current().flatMap(list -> list.stream().filter(it -> it.id().equals(id)).findFirst());
    }


    /** 그 Hermes provider 를 쓰는 선언이다. 공용 provider 이거나 선언을 읽지 못했으면 비어 있다. */
    public Optional<ModelProviderDeclaration> byHermesProvider(String hermesProvider) {
        if (hermesProvider == null) {
            return Optional.empty();
        }
        return current().flatMap(list -> list.stream().filter(it -> hermesProvider.equals(it.hermesProvider())).findFirst());
    }


    /**
     * 이미 읽어 둔 선언이다. 대시보드를 다시 묻지 않고 잠금도 기다리지 않는다.
     * 도구 판정처럼 답이 없으면 호출이 막히는 길이 쓴다.
     */
    public Optional<ModelProviderDeclaration> cachedByHermesProvider(String hermesProvider) {
        if (hermesProvider == null) {
            return Optional.empty();
        }
        List<ModelProviderDeclaration> list = known;
        if (list == null) {
            return Optional.empty();
        }
        return list.stream().filter(it -> hermesProvider.equals(it.hermesProvider())).findFirst();
    }


    /** 그 Hermes provider 가 개인 구독 선언의 것이면 화면에 쓸 이름이다. 아니면 null 이다. */
    public String labelOf(String hermesProvider) {
        return byHermesProvider(hermesProvider).map(ModelProviderDeclaration::providerLabel).orElse(null);
    }


    /** 읽은 선언들의 Hermes provider 이름이다. 읽지 못했으면 비어 있다. */
    public Set<String> personalProviders() {
        return current()
            .map(list -> list.stream().map(ModelProviderDeclaration::hermesProvider).collect(Collectors.toUnmodifiableSet()))
            .orElse(Set.of());
    }
}
