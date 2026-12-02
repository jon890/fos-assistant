package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesConnectorSecretsClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** 대시보드의 {@code /api/connector-secrets/} 경로를 부른다. 값은 로그와 예외에 넣지 않는다. */
@Component
public class HttpHermesConnectorSecretsClient implements HermesConnectorSecretsClient {
    private final RestClient client;
    private final String baseUrl;
    private final String token;


    public HttpHermesConnectorSecretsClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = properties.dashboardBaseUrl().replaceAll("/$", "");
        this.token = properties.dashboardToken();
    }


    @Override
    public Exported export(String vault, String connectorId, List<String> profiles) {
        JsonNode body = post("export", Map.of("vault", vault, "connector", connectorId, "profiles", profiles));
        final Source source;
        try {
            source = Source.valueOf(DashboardFields.requiredText(body, "source").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw DashboardCallFailed.malformed("source");
        }
        if (source != Source.VAULT && source != Source.ENV) {
            return new Exported(source, null);
        }
        JsonNode values = body.get("values");
        if (values == null || !values.isObject()) {
            throw DashboardCallFailed.malformed("values");
        }
        Map<String, String> read = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : values.properties()) {
            if (!entry.getValue().isString()) {
                throw DashboardCallFailed.malformed("values");
            }
            read.put(entry.getKey(), entry.getValue().asString());
        }
        return new Exported(source, read);
    }


    @Override
    public List<Purged> purge(String vault, String connectorId, String valuesUrl, List<String> profiles) {
        final JsonNode body;
        try {
            body = post("purge", Map.of("vault", vault, "connector", connectorId, "values_url", valuesUrl, "profiles", profiles));
        } catch (HttpClientErrorException.Conflict ex) {
            throw new PurgeBlocked();
        }
        JsonNode list = body.get("profiles");
        if (!DashboardFields.requiredBoolean(body, "ok") || list == null || !list.isArray()) {
            throw DashboardCallFailed.malformed("profiles");
        }
        List<Purged> purged = new ArrayList<>();
        for (JsonNode item : list) {
            purged.add(new Purged(DashboardFields.requiredText(item, "profile"), DashboardFields.requiredBoolean(item, "restart_required")));
        }
        return purged;
    }


    /** 409 는 부르는 쪽이 나눈다. 그 밖의 실패는 원문 없는 {@link DashboardCallFailed} 다. */
    private JsonNode post(String action, Map<String, Object> request) {
        try {
            JsonNode body = client.post()
                .uri(baseUrl + "/api/connector-secrets/" + action)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);
            if (body == null || !body.isObject()) {
                throw DashboardCallFailed.emptyBody();
            }
            return body;
        } catch (HttpClientErrorException.Conflict ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw HermesCallFailure.dashboard(ex);
        }
    }
}
