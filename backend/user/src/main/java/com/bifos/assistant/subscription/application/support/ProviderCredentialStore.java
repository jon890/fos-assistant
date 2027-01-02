package com.bifos.assistant.subscription.application.support;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.subscription.application.port.CredentialNotice;
import com.bifos.assistant.subscription.domain.PendingLogin;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import com.bifos.assistant.subscription.domain.type.LoginState;
import com.bifos.assistant.subscription.infra.ProviderCredentialsCodec;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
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
    private final Clock clock;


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
     * 기다리는 로그인도 함께 지운다. 둘 다 없으면 아무것도 하지 않는다.
     */
    @Transactional
    public void markRemoving(Long userId, String provider) {
        ProviderCredentials current = lockAndRead(userId);
        ProviderCredentials withoutLogin = current.withoutLogin(provider);
        ProviderCredentials next = withoutLogin.find(provider)
            .filter(credential -> credential.state() != CredentialState.REMOVING)
            .map(credential -> withoutLogin.put(credential.removing()))
            .orElse(withoutLogin);
        if (!next.equals(current)) {
            repository.storeJson(userId, ProviderCredentialsCodec.encode(next));
        }
    }


    /**
     * 기다리는 로그인을 둔다. 같은 선언의 앞 로그인은 바뀌고 토큰 항목은 그대로다.
     *
     * @return 두었는가. 그 선언의 토큰을 지우는 중이면 두지 않고 거짓이다
     */
    @Transactional
    public boolean putLogin(Long userId, PendingLogin login) {
        ProviderCredentials current = lockAndRead(userId);
        if (current.find(login.provider()).filter(credential -> credential.state() == CredentialState.REMOVING).isPresent()) {
            return false;
        }
        repository.storeJson(userId, ProviderCredentialsCodec.encode(current.putLogin(login)));
        return true;
    }


    /** 그 선언의 로그인을 상태에 관계없이 지운다. 없으면 아무것도 하지 않는다. */
    @Transactional
    public void removeLogin(Long userId, String provider) {
        ProviderCredentials current = lockAndRead(userId);
        if (current.findLogin(provider).isPresent()) {
            repository.storeJson(userId, ProviderCredentialsCodec.encode(current.withoutLogin(provider)));
        }
    }


    /** 아직 기다리는 같은 번호의 로그인일 때만 지운다. 관리자가 그 구독을 껐을 때 쓴다. */
    @Transactional
    public boolean removeWaitingLogin(Long userId, String provider, String loginId) {
        return changeWaiting(userId, provider, loginId, (current, login) -> current.withoutLogin(provider));
    }


    /** 아직 기다리는 같은 번호의 로그인일 때만 끝난 까닭을 적고 암호문과 코드를 비운다. */
    @Transactional
    public boolean endLogin(Long userId, String provider, String loginId, LoginState reason) {
        return changeWaiting(userId, provider, loginId, (current, login) -> current.putLogin(login.ended(reason)));
    }


    /** 아직 기다리는 같은 번호의 로그인일 때만 회사에 묻는 간격을 바꾼다. */
    @Transactional
    public boolean slowLogin(Long userId, String provider, String loginId, int intervalSeconds) {
        return changeWaiting(userId, provider, loginId, (current, login) -> current.putLogin(login.slowed(intervalSeconds)));
    }


    /**
     * 아직 기다리는 같은 번호의 로그인일 때만 그 로그인을 지우고 토큰 항목을 넣는다. 둘은 한 트랜잭션이다. 그 사이 취소했거나 연결을 끊었거나 새로
     * 시작했으면 넣지 않는다(rule-68).
     *
     * @return 넣었는가. 거짓이면 부르는 쪽은 받은 토큰을 버린다
     */
    @Transactional
    public boolean completeLogin(Long userId, String loginId, ProviderCredential credential) {
        return changeWaiting(userId, credential.provider(), loginId,
            (current, login) -> current.withoutLogin(credential.provider()).put(credential));
    }


    private boolean changeWaiting(
        Long userId, String provider, String loginId, BiFunction<ProviderCredentials, PendingLogin, ProviderCredentials> change) {
        List<String> rows = repository.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            return false;
        }
        ProviderCredentials current = ProviderCredentialsCodec.decode(rows.getFirst());
        Optional<PendingLogin> found = current.findLogin(provider).filter(login -> login.waiting() && login.loginId().equals(loginId));
        if (found.isEmpty()) {
            return false;
        }
        repository.storeJson(userId, ProviderCredentialsCodec.encode(change.apply(current, found.get())));
        return true;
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


    /**
     * 사용자 행을 잠그고 다시 읽어, 그 항목이 아직 같은 번호의 「입력됨」 일 때만 거절됨으로 바꾸고 알림을 보낸다. 둘은 한 트랜잭션이다.
     * 그 사이 새 토큰을 넣었으면 쓰지 않는다(rule-68, Claude 구독 설계 「인증 실패를 거절로 보는 조건」 5).
     *
     * @param notice 칸을 바꾼 뒤에 같은 트랜잭션에서 보낸다
     * @return 거절됨으로 바꿨는가
     */
    @Transactional
    public boolean markRejected(Long userId, String provider, String revision, CredentialNotice notice) {
        return replaceIf(userId, provider, revision,
            credential -> credential.state() == CredentialState.ACTIVE,
            credential -> credential.rejected(clock.instant()),
            notice);
    }


    /**
     * 사용자 행을 잠그고 다시 읽어, 그 항목이 아직 같은 번호의 「입력됨」 이고 미리 알림을 보내지 않았을 때만 보낸 시각을 적고 알림을 보낸다.
     *
     * @param notice 칸을 바꾼 뒤에 같은 트랜잭션에서 보낸다
     * @return 알렸는가
     */
    @Transactional
    public boolean markExpiryNoticed(Long userId, String provider, String revision, CredentialNotice notice) {
        return replaceIf(userId, provider, revision,
            credential -> credential.state() == CredentialState.ACTIVE && credential.expiryNoticeAt() == null,
            credential -> credential.expiryNoticed(clock.instant()),
            notice);
    }


    private boolean replaceIf(
        Long userId,
        String provider,
        String revision,
        Predicate<ProviderCredential> condition,
        UnaryOperator<ProviderCredential> change,
        CredentialNotice notice) {
        Objects.requireNonNull(notice);
        List<String> rows = repository.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            return false;
        }
        ProviderCredentials current = ProviderCredentialsCodec.decode(rows.getFirst());
        Optional<ProviderCredential> found = current.find(provider)
            .filter(credential -> credential.revision().equals(revision))
            .filter(condition);
        if (found.isEmpty()) {
            return false;
        }
        repository.storeJson(userId, ProviderCredentialsCodec.encode(current.put(change.apply(found.get()))));
        notice.send(userId);
        return true;
    }


    private ProviderCredentials lockAndRead(Long userId) {
        List<String> rows = repository.lockAndReadJson(userId);
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "the requesting user no longer exists");
        }
        return ProviderCredentialsCodec.decode(rows.getFirst());
    }
}
