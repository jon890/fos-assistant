package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * 대시보드 plugin 의 {@code GET /api/model-providers} 를 부른다.
 *
 * <p>필수 칸이 빠진 항목은 그 선언 id 만 경고로 남기고 버린다. 응답 원문과 예외 메시지는 남기지 않는다.
 */
@Slf4j
@Component
public class HttpHermesModelProviderClient implements HermesModelProviderClient {
    private final RestClient client;
    private final String baseUrl;
    private final String token;


    public HttpHermesModelProviderClient(HermesProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        this.baseUrl = properties.dashboardBaseUrl().replaceAll("/+$", "");
        this.token = properties.dashboardToken();
    }


    @Override
    public List<ModelProviderDeclaration> listProviders() {
        JsonNode body;
        try {
            body = client.get()
                .uri(baseUrl + "/api/model-providers")
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(JsonNode.class);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "model provider declarations are unavailable");
        }
        JsonNode providers = body == null ? null : body.get("providers");
        if (providers == null || !providers.isArray()) {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "model provider declarations are malformed");
        }
        List<ModelProviderDeclaration> result = new ArrayList<>();
        for (JsonNode entry : providers) {
            ModelProviderDeclaration declaration = declarationOf(entry);
            if (declaration == null) {
                log.warn("모양이 맞지 않는 provider 선언을 버린다 id={}", text(entry, "id"));
            } else {
                result.add(declaration);
            }
        }
        return List.copyOf(result);
    }


    private static ModelProviderDeclaration declarationOf(JsonNode entry) {
        String id = text(entry, "id");
        String categoryName = text(entry, "categoryName");
        String providerLabel = text(entry, "providerLabel");
        String hermesProvider = text(entry, "hermesProvider");
        JsonNode models = entry == null ? null : entry.get("models");
        JsonNode installable = entry == null ? null : entry.get("installable");
        if (id == null || categoryName == null || providerLabel == null || hermesProvider == null
            || models == null || !models.isArray() || models.isEmpty() || installable == null || !installable.isBoolean()) {
            return null;
        }
        List<ModelProviderDeclaration.Model> parsed = new ArrayList<>();
        for (JsonNode model : models) {
            String modelId = text(model, "id");
            String label = text(model, "label");
            List<String> efforts = texts(model.get("efforts"));
            if (modelId == null || label == null || efforts == null || efforts.isEmpty()) {
                return null;
            }
            parsed.add(new ModelProviderDeclaration.Model(modelId, label, efforts));
        }
        List<String> readers = texts(entry.get("tokenReaders"));
        if (readers == null) {
            return null;
        }
        return new ModelProviderDeclaration(
            id, categoryName, providerLabel, hermesProvider, parsed, readers, installable.booleanValue());
    }


    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() && !value.asText().isBlank() ? value.asText() : null;
    }


    /** 문자열 배열이다. 배열이 아니거나 문자열이 아닌 항목이 있으면 null 이다. */
    private static List<String> texts(JsonNode node) {
        if (node == null || !node.isArray()) {
            return null;
        }
        List<String> result = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isString() || value.asText().isBlank()) {
                return null;
            }
            result.add(value.asText());
        }
        return result;
    }
}
