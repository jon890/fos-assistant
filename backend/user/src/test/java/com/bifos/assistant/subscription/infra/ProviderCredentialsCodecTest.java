package com.bifos.assistant.subscription.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import com.bifos.assistant.subscription.domain.type.CredentialState;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code app_user.provider_credentials} 의 JSON 글이 옮긴 뒤에도 같은 항목으로 돌아오는지 본다. */
class ProviderCredentialsCodecTest {

    private static final Instant SAVED = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant NOTICED = Instant.parse("2026-06-02T00:00:00Z");

    /** 데이터베이스에 남은 버전 1 글이다. 칸 이름을 바꾸면 이 글을 읽지 못한다. */
    private static final String VERSION_ONE = """
            {"version":1,"items":[{"provider":"personal-sub","keyId":7,"sealed":"sealed","prefix":"sk-a","savedAt":"2026-06-01T00:00:00Z","revision":"rev-1","state":"REJECTED","rejectedNoticeAt":"2026-06-02T00:00:00Z","expiryNoticeAt":null}]}
            """.strip();


    @Test
    @DisplayName("칸이 비면 항목이 없고, 항목이 없으면 칸을 비우는 글을 돌려준다")
    void emptyValue() {
        assertThat(ProviderCredentialsCodec.decode(null).isEmpty()).isTrue();
        assertThat(ProviderCredentialsCodec.decode("  ").isEmpty()).isTrue();
        assertThat(ProviderCredentialsCodec.encode(ProviderCredentials.empty())).isNull();
    }


    @Test
    @DisplayName("항목을 글로 바꿨다가 다시 읽으면 상태와 알림 시각이 그대로다")
    void roundTrip() {
        ProviderCredential credential = new ProviderCredential(
            "personal-sub", 7L, "sealed", "sk-a", SAVED, "rev-1", CredentialState.REJECTED, NOTICED, null);

        ProviderCredentials decoded = ProviderCredentialsCodec.decode(
            ProviderCredentialsCodec.encode(new ProviderCredentials(List.of(credential))));

        assertThat(decoded.items()).containsExactly(credential);
        assertThat(decoded.find("personal-sub").orElseThrow().toString()).doesNotContain("sealed");
    }


    @Test
    @DisplayName("버전 1 저장 글을 읽으면 칸 이름이 지금 항목과 같다")
    void readsVersionOneShape() {
        ProviderCredential expected = new ProviderCredential(
            "personal-sub", 7L, "sealed", "sk-a", SAVED, "rev-1", CredentialState.REJECTED, NOTICED, null);

        assertThat(ProviderCredentialsCodec.decode(VERSION_ONE).items()).containsExactly(expected);
        assertThat(ProviderCredentialsCodec.encode(new ProviderCredentials(List.of(expected)))).isEqualTo(VERSION_ONE);
    }


    @Test
    @DisplayName("모르는 버전이나 깨진 글은 항목 없음으로 보지 않는다")
    void rejectsUnknownShape() {
        assertThatThrownBy(() -> ProviderCredentialsCodec.decode("{\"version\":2,\"items\":[]}"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("provider_credentials has an unknown version");
        assertThatThrownBy(() -> ProviderCredentialsCodec.decode("{"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("provider_credentials is not valid JSON");
    }
}
