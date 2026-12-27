package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import java.time.Clock;
import java.time.Instant;
import java.util.OptionalInt;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 범주 판정이 읽는 토큰 항목 상태다. {@code app_user.provider_credentials} 를 읽는다. */
@Component
@RequiredArgsConstructor
class StoredPersonalCredentials implements PersonalCredentials {

    private final ProviderCredentialStore store;
    private final Clock clock;


    @Override
    public boolean usable(Long userId, String declarationId) {
        return store.read(userId).find(declarationId).map(credential -> credential.state().usable()).orElse(false);
    }


    @Override
    public boolean rejectedOrExpired(Long userId, String declarationId, OptionalInt lifetimeDays) {
        Instant now = clock.instant();
        return store.read(userId)
            .find(declarationId)
            .map(credential -> credential.state() == CredentialState.REJECTED
                || lifetimeDays.isPresent() && !now.isBefore(credential.expiresAt(lifetimeDays.getAsInt())))
            .orElse(false);
    }


    @Override
    public boolean contains(Long userId, String declarationId) {
        return store.read(userId).find(declarationId).isPresent();
    }


    @Override
    public boolean containsAny(Long userId) {
        return !store.read(userId).items().isEmpty();
    }
}
