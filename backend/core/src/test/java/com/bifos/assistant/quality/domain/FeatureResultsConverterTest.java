package com.bifos.assistant.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 배포 뒤 확인의 기능별 결과를 저장한 글에서 다시 읽는다. */
class FeatureResultsConverterTest {

    @Test
    @DisplayName("모델 칸이 없던 옛 결과도 읽히고 모델은 비어 있다")
    void readsResultsWithoutModel() {
        List<FeatureResult> read = FeatureResultsConverter.read(
            "[{\"feature\":\"SEARCH\",\"status\":\"PASSED\",\"reasonCode\":null,\"elapsedMs\":10,\"conversationPublicId\":null,\"executionIds\":[]}]");

        assertThat(read).containsExactly(new FeatureResult(QualityFeature.SEARCH, FeatureStatus.PASSED, null, 10, null, List.of()));
    }


    @Test
    @DisplayName("고정한 모델과 실제로 돈 모델은 저장한 뒤에도 같고, 보관 기간이 지나 링크를 비워도 남는다")
    void keepsModels() {
        FeatureResult result = new FeatureResult(QualityFeature.SEARCH, FeatureStatus.FAILED, "MODEL_MISMATCH", 10, null, List.of(3L),
            new PinnedModel("personal-provider", "m1", "low"), List.of(new ServedModel("openai-codex", "frontier", null)));

        FeatureResult read = FeatureResultsConverter.read(FeatureResultsConverter.write(List.of(result))).getFirst();

        assertThat(read).isEqualTo(result);
        assertThat(read.withoutLinks().executionIds()).isEmpty();
        assertThat(read.withoutLinks().servedModels()).isEqualTo(result.servedModels());
        assertThat(read.withoutLinks().model()).isEqualTo(result.model());
    }
}
