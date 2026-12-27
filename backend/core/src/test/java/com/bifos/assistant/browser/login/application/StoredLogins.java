package com.bifos.assistant.browser.login.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 저장 서비스 대역 뒤에 둔 실제 {@link SavedLogins} 다. 로그인 흐름이 끝난 뒤 저장소에 남은 값, 방식, 시각을 본다. 줄은 메모리에 두고 암호화는 하지 않는다. */
final class StoredLogins {

    private final Map<String, BrowserSavedLogin> rows = new ConcurrentHashMap<>();
    final SavedLogins real;


    private StoredLogins(Clock clock) {
        BrowserSavedLoginRepository repository = mock(BrowserSavedLoginRepository.class);
        when(repository.findByUserIdAndSite(any(), any())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(1))));
        when(repository.save(any())).thenAnswer(call -> put(call.getArgument(0)));
        when(repository.saveAndFlush(any())).thenAnswer(call -> put(call.getArgument(0)));
        real = new SavedLogins(new SavedLoginProperties(true, false), new PlainCipher(), repository, clock,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), null, null, null, null, null, null);
    }


    /** 대역의 저장과 방식 기록을 실제 저장 서비스로 보낸다. */
    static StoredLogins behind(SavedLogins saved, Clock clock) {
        StoredLogins stored = new StoredLogins(clock);
        when(saved.available()).thenReturn(true);
        when(saved.savesFor(any(), any())).thenReturn(true);
        doAnswer(call -> stored.real.save(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4)))
            .when(saved).save(any(), any(), any(), any(), any());
        doAnswer(call -> stored.real.saveUnfinished(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4)))
            .when(saved).saveUnfinished(any(), any(), any(), any(), any());
        doAnswer(call -> {
            stored.real.rememberProvider(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
            return null;
        }).when(saved).rememberProvider(any(), any(), any(), any());
        return stored;
    }


    private BrowserSavedLogin put(BrowserSavedLogin row) {
        ReflectionTestUtils.setField(row, "id", rows.size() + 1L);
        rows.put(row.site(), row);
        return row;
    }


    /** 다른 카드가 확인된 값을 저장했다. */
    void savedElsewhere(Long userId, String site, String host, String username, String password) {
        real.save(userId, site, host, new LoginCredentials(username.getBytes(StandardCharsets.UTF_8), password.getBytes(StandardCharsets.UTF_8)));
    }


    BrowserSavedLogin row(String site) {
        return rows.get(site);
    }


    String password(String site) {
        return new String(Base64.getDecoder().decode(row(site).passwordSealed()), StandardCharsets.UTF_8);
    }


    /** 다음 자동 로그인이 읽을 방식이다. */
    LoginMethod.Kind method(String site) {
        return LoginMethod.parse(row(site).loginMethod()).map(LoginMethod::kind).orElse(null);
    }


    private static final class PlainCipher implements BinaryCipher {

        @Override
        public boolean enabled() {
            return true;
        }


        @Override
        public Optional<SealedText> sealBytes(Long ownerUserId, String aad, byte[] plain) {
            return Optional.of(new SealedText(Base64.getEncoder().encodeToString(plain), 1L));
        }


        @Override
        public Optional<byte[]> openBytes(Long keyId, Long ownerUserId, String aad, String sealed) {
            return Optional.of(Base64.getDecoder().decode(sealed));
        }
    }
}
