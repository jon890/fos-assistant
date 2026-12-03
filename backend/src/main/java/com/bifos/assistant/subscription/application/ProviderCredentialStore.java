package com.bifos.assistant.subscription.application;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.infra.ProviderCredentialRepository;
import com.bifos.assistant.subscription.infra.ProviderCredentialsCodec;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 한 명의 토큰 항목들을 읽고 쓴다. 쓰기는 사용자 행을 잠그고 다시 읽은 뒤 그 항목만 바꾼다(rule-68).
 *
 * <p>같은 사용자의 두 저장은 행 잠금으로 차례가 정해진다. 다른 선언의 항목은 건드리지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ProviderCredentialStore {

    private final ProviderCredentialRepository repository;


    /** 잠그지 않고 읽는다. 사용자가 없으면 빈 목록이다. */
    @Transactional(readOnly = true)
    public ProviderCredentials read(Long userId) {
        return ProviderCredentialsCodec.decode(repository.findJson(userId).orElse(null));
    }


    /** 같은 선언의 항목을 바꾸거나 더한다. */
    @Transactional
    public void put(Long userId, ProviderCredential credential) {
        ProviderCredentials current = lockAndRead(userId);
        repository.storeJson(userId, ProviderCredentialsCodec.encode(current.put(credential)));
    }


    /**
     * 그 선언의 항목을 「지우는 중」 으로 바꾸고 암호문을 비운다. profile 사본은 반영기가 지운 뒤 {@link #removeIfRemoving} 이 항목을 지운다.
     * 없거나 이미 지우는 중이면 아무것도 하지 않는다.
     */
    @Transactional
    public void markRemoving(Long userId, String provider) {
        ProviderCredentials current = lockAndRead(userId);
        current.find(provider)
            .filter(credential -> credential.state() != CredentialState.REMOVING)
            .ifPresent(credential -> repository.storeJson(userId, ProviderCredentialsCodec.encode(current.put(credential.removing()))));
    }


    /**
     * 사용자 행을 잠그고 다시 읽어, 그 항목이 아직 같은 번호의 「지우는 중」 일 때만 지운다. 그 사이 새 토큰을 넣었으면 지우지 않는다(rule-68).
     *
     * @return 지웠는가
     */
    @Transactional
    public boolean removeIfRemoving(Long userId, String provider, String revision) {
        List<String> rows = repository.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            return false;
        }
        ProviderCredentials current = ProviderCredentialsCodec.decode(rows.getFirst());
        boolean same = current.find(provider)
            .filter(credential -> credential.state() == CredentialState.REMOVING && credential.revision().equals(revision))
            .isPresent();
        if (same) {
            repository.storeJson(userId, ProviderCredentialsCodec.encode(current.without(provider)));
        }
        return same;
    }


    private ProviderCredentials lockAndRead(Long userId) {
        List<String> rows = repository.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "the requesting user no longer exists");
        }
        return ProviderCredentialsCodec.decode(rows.getFirst());
    }
}
