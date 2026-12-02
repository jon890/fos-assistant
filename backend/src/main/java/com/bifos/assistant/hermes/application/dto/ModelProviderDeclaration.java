package com.bifos.assistant.hermes.application.dto;

import java.util.List;
import java.util.Optional;

/**
 * 대시보드 plugin 이 낸 provider 선언 하나다(Claude 구독 설계 「provider 선언」). 개인 구독 범주 하나가 된다.
 *
 * <p>Control Plane 이 지금 쓰는 칸만 담는다. 토큰 형식과 가격, 실패 패턴은 그 칸을 쓰는 변경이 더한다.
 *
 * @param id 선언 id. 범주 id 이고 모델 설정 JSON 의 {@code personal} 키다
 * @param categoryName 화면의 범주 이름
 * @param providerLabel 실행 기록의 provider 이름
 * @param hermesProvider 실행 요청의 provider 에 넣는 Hermes provider 이름
 * @param models 관리자가 단계에 고를 수 있는 모델
 * @param tokenReaders profile 의 토큰을 읽는 다른 Hermes provider 이름
 * @param installable Hermes 에 그 provider 플러그인의 원본이 있는가
 */
public record ModelProviderDeclaration(
    String id,
    String categoryName,
    String providerLabel,
    String hermesProvider,
    List<Model> models,
    List<String> tokenReaders,
    boolean installable) {

    public ModelProviderDeclaration {
        models = List.copyOf(models);
        tokenReaders = List.copyOf(tokenReaders);
    }


    /** @param efforts 그 모델이 받는 강도. 낮은 것부터다 */
    public record Model(String id, String label, List<String> efforts) {

        public Model {
            efforts = List.copyOf(efforts);
        }
    }


    public Optional<Model> model(String modelId) {
        return models.stream().filter(model -> model.id().equals(modelId)).findFirst();
    }
}
