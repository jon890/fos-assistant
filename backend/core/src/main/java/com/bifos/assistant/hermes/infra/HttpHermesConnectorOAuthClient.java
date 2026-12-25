package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.application.port.ConnectorOAuthFlowConflict;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/** 대시보드의 서비스 토큰 경계다. 원격 오류 본문은 응답 해석이나 예외 메시지에 쓰지 않는다. */
@Component
@Slf4j
public class HttpHermesConnectorOAuthClient implements HermesConnectorOAuthClient {
    private static final String CLIENT_ID = "client_id";
    private static final String ACCESS_TOKEN = "access_token";
    private static final String REDIRECT_URI = "redirect_uri";
    private static final String CLIENT_SECRET = "client_secret";
    private static final String REFRESH_TOKEN = "refresh_token";

    private final RestClient client;
    private final String baseUrl;
    private final String dashboardToken;


    public HttpHermesConnectorOAuthClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        client = RestClient.builder().requestFactory(factory).build();
        baseUrl = properties.dashboardBaseUrl().replaceAll("/$", "");
        dashboardToken = properties.dashboardToken();
    }


    @Override
    public String authorizeUrl(Authorization request) {
        return requiredText(post("authorize-url", new AuthorizeBody(
            request.connectorId(), request.mode().word(), request.clientId(), request.redirectUri(), request.state(),
            request.appSlug(), request.codeChallenge())), "url");
    }


    @Override
    public Grant exchangeStateless(Exchange request) {
        Credentials app = request.credentials();
        return grant(post("exchange", new ExchangeBody(
            request.vault(), request.connectorId(), app.clientId(), app.clientSecret(), request.nonce(), request.code(),
            request.redirectUri(), request.tokenUrl(), request.codeVerifier(), true)), null, true);
    }


    @Override
    public void discard(String vault, String connectorId, String nonce, Credentials credentials, String accessToken) {
        requireOk(post("discard", new DiscardBody(
            vault, connectorId, credentials.clientId(), credentials.clientSecret(), nonce, accessToken)));
    }


    @Override
    public Grant refresh(String vault, String connectorId, Credentials credentials, String refreshToken) {
        return grant(post("refresh", new TokenBody(
            vault, connectorId, credentials.clientId(), credentials.clientSecret(), null, refreshToken)), refreshToken, false);
    }


    @Override
    public Outcome revoke(String vault, String connectorId, Credentials credentials, String accessToken, String refreshToken) {
        return outcome(post("revoke", new TokenBody(
            vault, connectorId, credentials.clientId(), credentials.clientSecret(), accessToken, refreshToken)));
    }


    /** 대시보드 OAuth 경로에 보내는 본문이다. 앱 비밀값과 토큰이 실리므로 문자열 표현에 값을 넣지 않는다. */
    private sealed interface OAuthBody {
    }

    private record AuthorizeBody(
        @NonNull String connector, @NonNull String mode, @NonNull @JsonProperty(CLIENT_ID) String clientId,
        @NonNull @JsonProperty(REDIRECT_URI) String redirectUri, @NonNull String state,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("app_slug") String appSlug,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("code_challenge") String codeChallenge) implements OAuthBody {
        @Override
        public String toString() {
            return "AuthorizeBody[값 생략]";
        }
    }

    private record ExchangeBody(
        @NonNull String vault, @NonNull String connector, @NonNull @JsonProperty(CLIENT_ID) String clientId,
        @NonNull @JsonProperty(CLIENT_SECRET) String clientSecret, String nonce, String code,
        @JsonProperty(REDIRECT_URI) String redirectUri, @JsonProperty("token_url") String tokenUrl,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("code_verifier") String codeVerifier,
        boolean stateless) implements OAuthBody {
        @Override
        public String toString() {
            return "ExchangeBody[값 생략]";
        }
    }

    private record DiscardBody(
        @NonNull String vault, @NonNull String connector, @NonNull @JsonProperty(CLIENT_ID) String clientId,
        @NonNull @JsonProperty(CLIENT_SECRET) String clientSecret, String nonce,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty(ACCESS_TOKEN) String accessToken) implements OAuthBody {
        @Override
        public String toString() {
            return "DiscardBody[값 생략]";
        }
    }

    /** 갱신과 허락 취소의 본문이다. {@code access_token} 은 취소가 알 때만 싣는다. */
    private record TokenBody(
        @NonNull String vault, @NonNull String connector, @NonNull @JsonProperty(CLIENT_ID) String clientId,
        @NonNull @JsonProperty(CLIENT_SECRET) String clientSecret,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty(ACCESS_TOKEN) String accessToken,
        @JsonProperty(REFRESH_TOKEN) String refreshToken) implements OAuthBody {
        @Override
        public String toString() {
            return "TokenBody[값 생략]";
        }
    }


    private JsonNode post(String action, OAuthBody body) {
        try {
            ResponseEntity<JsonNode> response = client.post()
                .uri(baseUrl + "/api/connector-oauth/" + action)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + dashboardToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toEntity(JsonNode.class);
            JsonNode payload = response.getBody();
            if (!response.getStatusCode().is2xxSuccessful()) {
                log.warn("dashboard OAuth request failed action={} status={}", action, response.getStatusCode().value());
                return null;
            }
            return payload != null && payload.isObject() ? payload : null;
        } catch (HttpClientErrorException.Conflict ex) {
            throw new ConnectorOAuthFlowConflict();
        } catch (RestClientResponseException ex) {
            log.warn("dashboard OAuth request failed action={} status={} exception={}",
                action, ex.getStatusCode().value(), ex.getClass().getSimpleName());
            return null;
        } catch (RestClientException ex) {
            log.warn("dashboard OAuth request failed action={} exception={}", action, ex.getClass().getSimpleName());
            return null;
        }
    }


    private static Token token(JsonNode body) {
        Outcome result = outcome(body);
        if (result != Outcome.OK) {
            return new Token(result, null, null);
        }
        String accessToken = text(body, ACCESS_TOKEN);
        JsonNode expiry = body.get("expires_at");
        if (accessToken == null || expiry == null
            || (!expiry.isNull() && (!expiry.isIntegralNumber() || !expiry.canConvertToLong() || expiry.longValue() <= 0))) {
            return new Token(Outcome.UNAVAILABLE, null, null);
        }
        try {
            Instant expiresAt = expiry.isNull() ? null : Instant.ofEpochSecond(expiry.longValue());
            return new Token(Outcome.OK, accessToken, expiresAt);
        } catch (DateTimeException ex) {
            return new Token(Outcome.UNAVAILABLE, null, null);
        }
    }


    /**
     * 파일 없는 교환과 갱신의 응답이다. refresh token 이 빠졌으면 교환은 받을 수 없는 답이라 {@code UNAVAILABLE} 이고, 갱신은 보낸 값으로 본다.
     *
     * @param sent 갱신에 보낸 refresh token. 교환이면 null
     * @param scopes 받은 scope 와 설치 여부를 읽는가. 교환만 읽는다
     */
    private static Grant grant(JsonNode body, String sent, boolean scopes) {
        Token token = token(body);
        if (token.outcome() != Outcome.OK) {
            return Grant.failed(token.outcome());
        }
        JsonNode refresh = body.get(REFRESH_TOKEN);
        String refreshToken = refresh == null && sent != null ? sent : text(body, REFRESH_TOKEN);
        List<String> granted = new ArrayList<>();
        JsonNode list = scopes ? body.get("granted_scopes") : null;
        if (list != null && !list.isArray()) {
            return Grant.failed(Outcome.UNAVAILABLE);
        }
        if (list != null) {
            for (JsonNode scope : list) {
                if (!scope.isString()) {
                    return Grant.failed(Outcome.UNAVAILABLE);
                }
                granted.add(scope.asString());
            }
        }
        if (refreshToken == null) {
            return Grant.failed(Outcome.UNAVAILABLE);
        }
        // 설치 여부는 GitHub 교환만 준다. 칸이 없거나(옛 대시보드, 다른 제공자) 참거짓이 아니면 모른다고 본다.
        JsonNode installed = scopes ? body.get("installed") : null;
        return new Grant(token, refreshToken, granted, installed != null && installed.isBoolean() ? installed.booleanValue() : null);
    }


    private static Outcome outcome(JsonNode body) {
        return Outcome.fromWord(text(body, "outcome"));
    }


    private static void requireOk(JsonNode body) {
        JsonNode value = body == null ? null : body.get("ok");
        if (value == null || !value.isBoolean() || !value.booleanValue()) {
            throw new IllegalStateException("OAuth dashboard request failed");
        }
    }


    private static String requiredText(JsonNode body, String field) {
        String value = text(body, field);
        if (value == null) {
            throw new IllegalStateException("OAuth dashboard request failed");
        }
        return value;
    }


    private static String text(JsonNode body, String field) {
        JsonNode value = body == null ? null : body.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
