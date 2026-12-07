package com.bifos.assistant.usecase.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import com.bifos.assistant.usecase.domain.UseCaseCategories;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 플러그인이 필요 없는 사용 사례의 「이렇게 할게요」 단계와 그 규칙을 본다(docs/features/agent/task-catalog/design.md 의 「템플릿 선언의 단계(PR1)」).
 * 규칙에 어긋난 파일이 기동을 멈추는 것은 {@code loadGeneral} 이 같은 {@code ConnectorUseCase.validSteps} 를 쓰는 것으로 본다.
 */
class UseCasesStepsTest {

    @Test
    @DisplayName("플러그인이 필요 없는 사례는 모두 단계를 2개에서 4개 갖고, 범주는 서버 범주 목록 안에 있다")
    void generalCasesHaveStepsAndKnownCategories() {
        List<UseCaseCard> cards = UseCases.loadGeneral();

        assertThat(cards).isNotEmpty().allSatisfy(card -> {
            assertThat(card.steps()).hasSizeBetween(ConnectorUseCase.STEPS_MIN, ConnectorUseCase.STEPS_MAX);
            assertThat(card.steps()).allSatisfy(step -> assertThat(step).isNotBlank().hasSizeLessThanOrEqualTo(40));
            assertThat(UseCaseCategories.IDS).contains(card.category());
        });
    }


    @Test
    @DisplayName("단계 규칙은 없음과 2개에서 4개, 40자를 받고 1개, 5개, 빈 글, 41자, null 단계를 받지 않는다")
    void stepRules() {
        assertThat(ConnectorUseCase.validSteps(null)).isTrue();
        assertThat(ConnectorUseCase.validSteps(List.of())).isTrue();
        assertThat(ConnectorUseCase.validSteps(List.of("가", "나"))).isTrue();
        assertThat(ConnectorUseCase.validSteps(List.of("가", "나", "다", " " + "라".repeat(40) + " "))).isTrue();

        assertThat(ConnectorUseCase.validSteps(List.of("가"))).isFalse();
        assertThat(ConnectorUseCase.validSteps(List.of("가", "나", "다", "라", "마"))).isFalse();
        assertThat(ConnectorUseCase.validSteps(List.of("가", "  "))).isFalse();
        assertThat(ConnectorUseCase.validSteps(List.of("가", "나".repeat(41)))).isFalse();
        assertThat(ConnectorUseCase.validSteps(Arrays.asList("가", null))).isFalse();
    }
}
