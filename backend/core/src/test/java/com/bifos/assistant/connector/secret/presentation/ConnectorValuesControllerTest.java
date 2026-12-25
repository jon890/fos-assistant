package com.bifos.assistant.connector.secret.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialRedeemed;
import com.bifos.assistant.connector.secret.application.dto.CredentialRejection;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConnectorValuesControllerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final ConnectorValuesController controller = new ConnectorValuesController(credentials);


    @Test
    @DisplayName("값 받기의 답은 값과 토큰 통로 두 칸이고 단추 연결이 아니면 통로가 null 이며, 거절은 까닭 한 칸이다")
    void keepsExactBodies() {
        when(credentials.redeem(any(), any(), any())).thenReturn(new CredentialRedeemed(null, Map.of("token", "test-value"), null),
            new CredentialRedeemed(null, Map.of(), "https://control.example/token"), new CredentialRedeemed(CredentialRejection.values()[0], null, null));

        assertThat(JSON.writeValueAsString(controller.values(null).getBody())).isEqualTo("{\"values\":{\"token\":\"test-value\"},\"oauth_token_url\":null}");
        assertThat(JSON.writeValueAsString(controller.values(null).getBody()))
            .isEqualTo("{\"values\":{},\"oauth_token_url\":\"https://control.example/token\"}");
        var rejected = controller.values(null);
        assertThat(rejected.getStatusCode().value()).isEqualTo(CredentialRejection.values()[0].status());
        assertThat(JSON.writeValueAsString(rejected.getBody())).isEqualTo("{\"error\":\"" + CredentialRejection.values()[0].word() + "\"}");
    }
}
