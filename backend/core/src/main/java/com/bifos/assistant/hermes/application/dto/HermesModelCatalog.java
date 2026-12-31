package com.bifos.assistant.hermes.application.dto;

import java.util.List;
import java.util.Map;

/**
 * profile 로 고를 수 있는 provider 와 모델이다.
 *
 * <p>{@code GET /api/model/options} 를 읽은 것이다. 인증되지 않았거나 모델이 없는 provider 는 담지 않는다.
 *
 * @param defaultProvider 그 profile 의 기본 provider. Hermes 가 주지 않으면 null
 * @param defaultModel 그 profile 의 기본 모델. Hermes 가 주지 않으면 null
 * @param providers 고를 수 있는 provider. Hermes 가 준 차례 그대로다
 */
public record HermesModelCatalog(
    String defaultProvider, String defaultModel, List<Provider> providers, List<String> unauthenticatedProviders) {

    /** 고를 수 있는 목록만 받은 경우의 생성자다. 인증 안 됨을 밝히지 않은 제공사를 추정하지 않는다. */
    public HermesModelCatalog(String defaultProvider, String defaultModel, List<Provider> providers) {
        this(defaultProvider, defaultModel, providers, List.of());
    }


    /**
     * @param slug Hermes 가 부르는 provider 이름
     * @param name 화면에 보일 이름. Hermes 가 주지 않으면 {@code slug} 다
     * @param models 그 provider 의 모델 이름. Hermes 가 준 차례 그대로다
     * @param reasoning 모델 이름을 열쇠로 한 reasoning 지원과 끄기 지원. 모든 모델이 표에 있다. Hermes 가 밝히지
     * 않은 칸은 {@code UNKNOWN} 이다
     */
    public record Provider(String slug, String name, List<String> models, Map<String, ReasoningCapability> reasoning) {
    }
}
