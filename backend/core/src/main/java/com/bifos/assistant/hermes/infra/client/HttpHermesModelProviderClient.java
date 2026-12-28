package com.bifos.assistant.hermes.infra.client;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderClient;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.PatternSyntaxException;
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
            || models == null || !models.isArray() || installable == null || !installable.isBoolean()) {
            return null;
        }
        List<ModelProviderDeclaration.Model> parsed = new ArrayList<>();
        for (JsonNode model : models) {
            String modelId = text(model, "id");
            String label = text(model, "label");
            List<String> efforts = texts(model.get("efforts"));
            if (modelId == null || label == null || efforts == null) {
                return null;
            }
            parsed.add(new ModelProviderDeclaration.Model(modelId, label, efforts));
        }
        List<String> readers = texts(entry.get("tokenReaders"));
        if (readers == null) {
            return null;
        }
        return new ModelProviderDeclaration(
            id, categoryName, providerLabel, hermesProvider, parsed, readers, installable.booleanValue(),
            credentialOf(id, entry.get("credential")), pricingOf(entry.get("pricing")), failuresOf(id, entry.get("failures")), catalogOf(id, entry),
            appearanceOf(text(entry.get("appearance"), "color"), text(entry.get("appearance"), "letters")));
    }


    /** 모델 목록 칸이다. {@code modelsRead} 가 없으면 이 칸을 모르는 옛 plugin 이라 null 이다. 정규식을 읽지 못하면 추가만 막는다. */
    private static ModelProviderDeclaration.ModelCatalog catalogOf(String id, JsonNode entry) {
        JsonNode read = entry.get("modelsRead");
        if (read == null || !read.isBoolean()) {
            return null;
        }
        String version = text(entry, "runtimeVersion");
        String prefix = text(entry, "modelNamePrefix");
        List<ModelProviderDeclaration.OmittedModel> omitted = new ArrayList<>();
        for (JsonNode item : entry.path("omittedModels")) {
            omittedModel(id, text(item, "id"), text(item, "reason")).ifPresent(omitted::add);
        }
        try {
            return new ModelProviderDeclaration.ModelCatalog(read.booleanValue(), version, text(entry, "modelIdPattern"), prefix, omitted);
        } catch (PatternSyntaxException ex) {
            log.warn("모델 이름 형식을 읽지 못해 모델을 추가할 수 없는 선언으로 본다 id={}", id);
            return new ModelProviderDeclaration.ModelCatalog(read.booleanValue(), version, null, prefix, omitted);
        }
    }


    /** 목록에서 뺀 모델 하나다. 이름이 없거나 모르는 까닭이면 비어 있고 그 항목만 건너뛴다. */
    private static Optional<ModelProviderDeclaration.OmittedModel> omittedModel(String id, String model, String reason) {
        try {
            return Optional.of(new ModelProviderDeclaration.OmittedModel(
                Objects.requireNonNull(model), ModelProviderDeclaration.ModelOmission.valueOf(reason)));
        } catch (IllegalArgumentException | NullPointerException ex) {
            log.warn("목록에서 뺀 모델 항목을 읽지 못해 건너뛴다 id={} reason={}", id, reason);
            return Optional.empty();
        }
    }


    /** 표식 칸이다. 없거나 모양이 틀리면 null 이고 화면이 표식 없이 그린다. */
    private static ModelProviderDeclaration.Appearance appearanceOf(String color, String letters) {
        return color == null || letters == null ? null : new ModelProviderDeclaration.Appearance(color, letters);
    }


    /** 가격 칸이다. 없거나 모양이 틀리면 null 이고 그 선언의 실행은 가격을 찾지 않는다. */
    private static ModelProviderDeclaration.Pricing pricingOf(JsonNode node) {
        String provider = text(node, "provider");
        if (provider == null) {
            return null;
        }
        List<String> suffixes = node.get("stripSuffixes") == null ? List.of() : texts(node.get("stripSuffixes"));
        return new ModelProviderDeclaration.Pricing(provider, suffixes == null ? List.of() : suffixes);
    }


    /** 실패 패턴이다. 모르는 종류나 읽히지 않는 패턴의 항목만 뺀다. 패턴 원문은 로그에 남기지 않는다. */
    private static List<ModelProviderDeclaration.Failure> failuresOf(String id, JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ModelProviderDeclaration.Failure> result = new ArrayList<>();
        for (JsonNode item : node) {
            String kind = text(item, "kind");
            String pattern = text(item, "pattern");
            String notice = text(item, "notice");
            try {
                result.add(new ModelProviderDeclaration.Failure(
                    ModelProviderDeclaration.FailureKind.valueOf(kind), pattern, notice));
            } catch (IllegalArgumentException | NullPointerException ex) {
                // PatternSyntaxException 도 IllegalArgumentException 이다
                log.warn("실패 패턴 항목을 읽지 못해 뺀다 id={} kind={}", id, kind);
            }
        }
        return List.copyOf(result);
    }


    /**
     * 토큰 칸을 읽는다. 칸이 없거나 모양이 틀리면 null 이고 그 선언에는 토큰을 넣을 수 없다. 범주와 모델은 그대로 쓴다.
     * 정규식이 Java 에서 읽히지 않을 때도 같다. 정규식 원문은 로그에 남기지 않는다.
     */
    private static ModelProviderDeclaration.Credential credentialOf(String id, JsonNode node) {
        String pattern = text(node, "pattern");
        JsonNode lifetime = node == null ? null : node.get("lifetimeDays");
        JsonNode notice = node == null ? null : node.get("noticeBeforeDays");
        // 스스로 갱신하는 구독의 선언에는 수명과 미리 알림이 없다
        if (pattern == null || lifetime != null && (!lifetime.isInt() || lifetime.intValue() <= 0)
            || notice != null && (!notice.isInt() || notice.intValue() < 0)) {
            log.warn("토큰 칸이 맞지 않아 토큰을 넣을 수 없는 선언으로 본다 id={}", id);
            return null;
        }
        JsonNode guide = node.get("guide");
        List<String> notices = guide == null || guide.get("notices") == null ? List.of() : texts(guide.get("notices"));
        if (notices == null) {
            log.warn("토큰 안내가 맞지 않아 토큰을 넣을 수 없는 선언으로 본다 id={}", id);
            return null;
        }
        try {
            return new ModelProviderDeclaration.Credential(
                pattern, lifetime == null ? null : lifetime.intValue(), notice == null ? null : notice.intValue(),
                text(guide, "howTo"), notices, text(node, "login"));
        } catch (PatternSyntaxException ex) {
            log.warn("토큰 형식을 읽지 못해 토큰을 넣을 수 없는 선언으로 본다 id={}", id);
            return null;
        }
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
