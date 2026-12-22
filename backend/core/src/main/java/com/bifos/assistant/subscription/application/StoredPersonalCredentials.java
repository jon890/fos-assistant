package com.bifos.assistant.subscription.application;

import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 범주 판정이 읽는 토큰 항목 상태다. {@code app_user.provider_credentials} 를 읽는다. */
@Component
@RequiredArgsConstructor
class StoredPersonalCredentials implements PersonalCredentials {

    private final ProviderCredentialStore store;


    @Override
    public boolean usable(Long userId, String declarationId) {
        return store.read(userId).find(declarationId).map(credential -> credential.state().usable()).orElse(false);
    }


    @Override
    public boolean rejected(Long userId, String declarationId) {
        return store.read(userId).find(declarationId).map(credential -> credential.state() == CredentialState.REJECTED).orElse(false);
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
