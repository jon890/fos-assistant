package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.model.domain.type.ModelTier;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModelTierContractTest {

    @Test
    @DisplayName("공용 모델 단계 스키마는 Java 모델 단계와 화면에 그릴 순서까지 일치한다")
    void matchesJavaModelTiersInOrder() {
        Schema<?> schema = ContractFiles.load().getComponents().getSchemas().get("ModelTier");

        assertThat(schema.getEnum().stream().map(Object::toString).toList())
            .containsExactlyElementsOf(Arrays.stream(ModelTier.values()).map(Enum::name).toList());
    }
}
