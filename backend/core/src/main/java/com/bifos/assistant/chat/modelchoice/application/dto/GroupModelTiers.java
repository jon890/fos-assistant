package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.List;

/**
 * 그룹에 저장된 범주별 단계 정의와 그룹 기본 단계다. 관리자가 고치려고 읽는다.
 *
 * <p>저장된 값 그대로다. provider 를 비운 단계는 비운 채 싣는다. 어느 에이전트의 기본 provider 로도 채우지 않는다.
 *
 * @param tiers 공용 범주의 칸 다섯
 * @param groupDefaultCategory 저장된 그룹 기본 범주. null 이면 공용이다. 그 범주를 꺼도 저장된 값 그대로다
 * @param sharedName 관리자가 정한 공용 범주 이름. 정하지 않았으면 null 이다
 * @param nameSource 이름을 정하지 않았을 때 화면이 이름을 만들 provider. 채운 첫 칸의 provider 이고, 그 칸이 provider 를
 * 비운 옛 정의이거나 모든 칸이 비었으면 null 이다
 * @param providersRead Control Plane 이 뜬 뒤 provider 선언을 한 번이라도 읽었는가
 * @param personal 읽은 선언과 저장된 개인 구독 범주. 선언 차례가 먼저고, 선언에 없는 저장된 범주가 뒤다
 */
public record GroupModelTiers(
    List<ModelTierOptions.Tier> tiers,
    ModelTier groupDefaultTier,
    String groupDefaultCategory,
    String sharedName,
    String nameSource,
    boolean providersRead,
    List<PersonalCategoryView> personal) {

    /**
     * 개인 구독 범주 하나다.
     *
     * @param declared 지금 읽은 선언에 그 id 가 있는가. 거짓이면 관리자는 끄거나 비우기만 한다
     * @param installable Hermes 에 그 provider 플러그인의 원본이 있는가. 거짓이면 켜지 못한다
     * @param tiers 칸 다섯. provider 는 비어 있다
     * @param models 단계에 고를 수 있는 모델. 선언의 목록이 먼저고, 목록에 없는 추가한 이름이 뒤다
     * @param tokenReaders 그 범주의 토큰을 읽는 다른 provider. 화면이 공용 단계 옆 안내에 쓴다
     * @param modelsRead 이번에 모델 목록을 읽었는가
     * @param runtimeVersion 모델 목록을 읽은 실행 프로그램의 버전. 모르면 null 이다
     * @param omittedModels 목록에서 뺀 모델과 까닭
     * @param addedModels 관리자가 추가한 모델 이름 전체
     */
    public record PersonalCategoryView(
        String id,
        String categoryName,
        boolean declared,
        boolean installable,
        boolean enabled,
        List<ModelTierOptions.Tier> tiers,
        List<Model> models,
        List<String> tokenReaders,
        boolean modelsRead,
        String runtimeVersion,
        List<ModelProviderDeclaration.OmittedModel> omittedModels,
        List<String> addedModels) {
    }

    /**
     * 단계에 고를 수 있는 모델 하나다.
     *
     * @param efforts 고를 수 있는 강도. 목록의 모델이 비었으면 강도를 받지 않는다. 추가한 모델은 지원을 몰라 아는 강도를 모두 낸다
     */
    public record Model(String id, String label, List<String> efforts, ModelSource source) {

        /** 관리자가 이름으로 추가한 모델이다. */
        public static Model added(String id, String label) {
            return new Model(id, label, ModelChoice.REASONING_EFFORTS, ModelSource.ADDED);
        }


        /** 이 모델의 단계에 저장할 수 있는 강도인가. null 은 강도를 받지 않거나 지원을 모르는 모델만 받는다. */
        public boolean accepts(String effort) {
            return effort == null ? efforts.isEmpty() || source == ModelSource.ADDED : efforts.contains(effort);
        }
    }
}
