package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftJobStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import com.bifos.assistant.orchestration.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.application.dto.AskState;
import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 대화 영역 작업 경로의 응답 enum 칸이 Java enum 과 같은 값 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class ChatWorkEnumContractTest {

    static Stream<Arguments> enums() {
        return Stream.of(
            Arguments.of("LoginCardState", "step", LoginStep.class),
            Arguments.of("TaskCardView", "state", TaskCardState.class),
            Arguments.of("SubtaskLineView", "state", SubtaskLineState.class),
            Arguments.of("HandoffView", "need", HandoffNeed.class),
            Arguments.of("HandoffCloseView", "result", HandoffCloseResult.class),
            Arguments.of("TaskStopView", "result", TaskStopResult.class),
            Arguments.of("ContentDraftJobView", "status", ContentDraftJobStatus.class),
            Arguments.of("FinishedItem", "kind", FinishedKind.class),
            Arguments.of("FinishedItem", "state", FinishedState.class),
            Arguments.of("FinishedLine", "kind", FinishedKind.class),
            Arguments.of("FinishedLine", "state", FinishedState.class),
            Arguments.of("FinishedMember", "state", FinishedState.class),
            Arguments.of("WorkAskView", "closedReason", AskClosedReason.class),
            Arguments.of("TaskCatalogSuggestions", "state", SuggestionsView.State.class));
    }


    @ParameterizedTest(name = "{0}.{1} 칸의 계약 값이 {2} 와 같다")
    @DisplayName("작업 경로 응답의 enum 칸 값이 Java enum 과 같다")
    @MethodSource("enums")
    void propertyEnumMatchesJava(String schema, String property, Class<? extends Enum<?>> type) {
        Schema<?> owner = ContractFiles.load().getComponents().getSchemas().get(schema);
        Schema<?> found = owner.getProperties().get(property);

        assertThat(values(found)).as(schema + "." + property).containsExactlyInAnyOrderElementsOf(names(type));
    }


    @ParameterizedTest(name = "공용 스키마 {0} 의 계약 값이 Java enum 과 같다")
    @DisplayName("작업 경로가 쓰는 공용 enum 스키마 값이 Java enum 과 같다")
    @MethodSource("shared")
    void sharedEnumMatchesJava(String schema, Class<? extends Enum<?>> type) {
        Schema<?> found = ContractFiles.load().getComponents().getSchemas().get(schema);

        assertThat(values(found)).as(schema).containsExactlyInAnyOrderElementsOf(names(type));
    }


    static Stream<Arguments> shared() {
        return Map.<String, Class<? extends Enum<?>>>of("AskState", AskState.class, "WorkPlanState", WorkPlanView.State.class).entrySet().stream()
            .map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
    }


    private static List<String> values(Schema<?> schema) {
        return schema.getEnum().stream().filter(Objects::nonNull).map(Object::toString).toList();
    }


    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }
}
