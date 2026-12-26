package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 관리자 영역의 enum 스키마가 직접 쓴 Java enum 과 같은 값 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class AdminEnumContractTest {

    static Stream<Arguments> enums() {
        return Stream.of(
            Arguments.of("ToolDenialReason", ActionDenyReason.class),
            Arguments.of("EvalCause", EvalCause.class),
            Arguments.of("EvalItemStatus", EvalItemStatus.class));
    }


    @ParameterizedTest(name = "{0} 스키마의 계약 값이 {1} 와 같다")
    @DisplayName("관리자 계약의 enum 값이 Java enum 이름과 같다")
    @MethodSource("enums")
    void schemaEnumMatchesJava(String schema, Class<? extends Enum<?>> type) {
        Schema<?> found = ReadOnlyContract.schemas().get(schema);
        List<String> values = found.getEnum().stream().filter(Objects::nonNull).map(Object::toString).toList();

        assertThat(values).as(schema).containsExactlyInAnyOrderElementsOf(Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
    }
}
