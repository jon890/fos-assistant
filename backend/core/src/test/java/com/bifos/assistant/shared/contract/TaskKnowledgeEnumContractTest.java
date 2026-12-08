package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskKnowledgeCleanupReason;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 개인 작업 지식 경로의 enum 스키마가 Java enum 과 같은 값 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class TaskKnowledgeEnumContractTest {

    static Stream<Arguments> enums() {
        return Stream.of(
            Arguments.of("TaskKnowledgeCleanupReason", TaskKnowledgeCleanupReason.class),
            Arguments.of("TaskKnowledgeReviewAction", PersonalTaskKnowledgeReview.Action.class));
    }


    @ParameterizedTest(name = "{0} 스키마의 계약 값이 {1} 와 같다")
    @DisplayName("작업 지식 정리 까닭과 정리 동작의 계약 값이 Java enum 이름과 같다")
    @MethodSource("enums")
    void schemaEnumMatchesJava(String schema, Class<? extends Enum<?>> type) {
        Schema<?> found = ContractFiles.load().getComponents().getSchemas().get(schema);
        List<String> values = found.getEnum().stream().filter(Objects::nonNull).map(Object::toString).toList();

        assertThat(values).as(schema).containsExactlyInAnyOrderElementsOf(Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
    }
}
