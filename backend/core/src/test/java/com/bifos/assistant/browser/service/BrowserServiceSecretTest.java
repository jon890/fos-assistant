package com.bifos.assistant.browser.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.service.application.BrowserServiceSecret;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserServiceSecretTest {

    @Test
    @DisplayName("처음 쓸 때 32바이트를 만들어 저장하고, 다시 뜬 뒤에도 같은 값을 읽는다")
    void createsOnceAndReadsTheSameValueAfterRestart() {
        InMemoryServerSecrets secrets = new InMemoryServerSecrets();

        byte[] first = new BrowserServiceSecret(secrets).secret();
        byte[] afterRestart = new BrowserServiceSecret(secrets).secret();

        assertThat(first).hasSize(ServiceKeys.KEY_BYTES);
        assertThat(afterRestart).isEqualTo(first);
        assertThat(Base64.getDecoder().decode(secrets.read(BrowserServiceSecret.SECRET_NAME).orElseThrow())).isEqualTo(first);
        assertThat(new BrowserServiceSecret(secrets).persistent()).isTrue();
    }


    @Test
    @DisplayName("KEK 가 없으면 저장소에 쓰지 않고 메모리에만 두며, 다시 뜨면 값이 바뀐다")
    void keepsTheValueInMemoryOnlyWithoutKek() {
        ServerSecrets unavailable = mock(ServerSecrets.class);
        when(unavailable.available()).thenReturn(false);
        BrowserServiceSecret secret = new BrowserServiceSecret(unavailable);

        byte[] first = secret.secret();

        assertThat(first).hasSize(ServiceKeys.KEY_BYTES);
        assertThat(secret.secret()).as("같은 프로세스").isEqualTo(first);
        assertThat(secret.persistent()).isFalse();
        assertThat(new BrowserServiceSecret(unavailable).secret()).as("다시 뜬 뒤").isNotEqualTo(first);
        verify(unavailable, never()).write(anyString(), anyString(), any(), any());
    }


    @Test
    @DisplayName("저장된 값의 모양이 맞지 않으면 새로 만들어 덮어쓴다")
    void replacesMalformedStoredValue() {
        InMemoryServerSecrets secrets = InMemoryServerSecrets.with(BrowserServiceSecret.SECRET_NAME, "not-a-key");

        byte[] value = new BrowserServiceSecret(secrets).secret();

        assertThat(value).hasSize(ServiceKeys.KEY_BYTES);
        assertThat(Base64.getDecoder().decode(secrets.read(BrowserServiceSecret.SECRET_NAME).orElseThrow())).isEqualTo(value);
    }
}
