package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.List;

/**
 * 그룹에 저장된 범주별 단계 정의와 그룹 기본 단계다. 관리자가 고치려고 읽는다.
 *
 * <p>저장된 값 그대로다. provider 를 비운 단계는 비운 채 싣는다. 어느 에이전트의 기본 provider 로도 채우지 않는다.
 *
 * @param tiers 공용 범주의 칸 다섯
 * @param sharedName 관리자가 정한 공용 범주 이름. 정하지 않았으면 null 이다
 * @param nameSource 이름을 정하지 않았을 때 화면이 이름을 만들 provider. 채운 첫 칸의 provider 이고, 그 칸이 provider 를
 * 비운 옛 정의이거나 모든 칸이 비었으면 null 이다
 * @param providersRead Control Plane 이 뜬 뒤 provider 선언을 한 번이라도 읽었는가
 * @param personal 읽은 선언과 저장된 개인 구독 범주. 선언 차례가 먼저고, 선언에 없는 저장된 범주가 뒤다
 */
public record GroupModelTiers(
    List<ModelTierOptions.Tier> tiers,
    ModelTier groupDefaultTier,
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
     * @param models 단계에 고를 수 있는 선언의 모델
     * @param tokenReaders 그 범주의 토큰을 읽는 다른 provider. 화면이 공용 단계 옆 안내에 쓴다
     */
    public record PersonalCategoryView(
        String id,
        String categoryName,
        boolean declared,
        boolean installable,
        boolean enabled,
        List<ModelTierOptions.Tier> tiers,
        List<ModelProviderDeclaration.Model> models,
        List<String> tokenReaders) {
    }
}
