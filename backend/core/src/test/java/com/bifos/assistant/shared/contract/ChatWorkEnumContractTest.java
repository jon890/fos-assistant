package com.bifos.assistant.shared.contract;

import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginProviderPressFailure;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaFallback;
import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftJobStatus;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionStartView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.worktree.domain.type.WorkTreeColumn;
import com.bifos.assistant.worktree.domain.type.WorkTreeKind;
import com.bifos.assistant.worktree.domain.type.WorkTreeStepKind;
import com.bifos.assistant.worktree.domain.type.WorkTreeWait;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 대화 영역 작업 경로의 응답 enum 칸이 Java enum 이나 문자열 상수와 같은 값 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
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
            Arguments.of("WorkAskView", "closedReason", AskClosedReason.class),
            Arguments.of("TaskCatalogSuggestions", "state", SuggestionsView.State.class));
    }


    @ParameterizedTest(name = "{0}.{1} 칸의 계약 값이 {2} 와 같다")
    @DisplayName("작업 경로 응답의 enum 칸 값이 Java enum 과 같다")
    @MethodSource("enums")
    void propertyEnumMatchesJava(String schema, String property, Class<? extends Enum<?>> type) {
        Schema<?> owner = ReadOnlyContract.schemas().get(schema);
        Schema<?> found = owner.getProperties().get(property);

        assertThat(values(found)).as(schema + "." + property).containsExactlyInAnyOrderElementsOf(names(type));
    }


    @ParameterizedTest(name = "공용 스키마 {0} 의 계약 값이 Java enum 과 같다")
    @DisplayName("작업 경로가 쓰는 공용 enum 스키마 값이 Java enum 과 같다")
    @MethodSource("shared")
    void sharedEnumMatchesJava(String schema, Class<? extends Enum<?>> type) {
        Schema<?> found = ReadOnlyContract.schemas().get(schema);

        assertThat(values(found)).as(schema).containsExactlyInAnyOrderElementsOf(names(type));
    }


    static Stream<Arguments> shared() {
        return Map.<String, Class<? extends Enum<?>>>ofEntries(
            Map.entry("AskState", AskState.class),
            Map.entry("SharedQuotaAction", SharedQuotaFallback.Action.class),
            Map.entry("AccountCardKind", AccountCardKind.class),
            Map.entry("AccountCardState", AccountCardState.class),
            Map.entry("WorkPlanState", WorkPlanView.State.class),
            Map.entry("DeliveryStatus", DeliveryStatus.class),
            Map.entry("SubtaskStatus", SubtaskStatus.class),
            Map.entry("LoginButtonUse", ButtonUse.class),
            Map.entry("LoginProviderPressFailure", LoginProviderPressFailure.class),
            Map.entry("LoginReopenView", LoginReopen.class),
            Map.entry("FinishedKindView", FinishedKind.class),
            Map.entry("FinishedStateView", FinishedState.class),
            Map.entry("WorkTreeKindView", WorkTreeKind.class),
            Map.entry("WorkTreeColumnView", WorkTreeColumn.class),
            Map.entry("WorkTreeWaitView", WorkTreeWait.class),
            Map.entry("WorkTreeStepKindView", WorkTreeStepKind.class),
            Map.entry("ConnectionActionSummary", ConnectionActionSummary.class),
            Map.entry("ToolsetTier", AgentToolPolicy.Tier.class)).entrySet().stream()
            .map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
    }


    static Stream<Arguments> refs() {
        return Stream.of(
            Arguments.of("SharedQuotaFallback", "action", "SharedQuotaAction"),
            Arguments.of("DeliveryRef", "status", "DeliveryStatus"),
            Arguments.of("DeliveryView", "status", "DeliveryStatus"),
            Arguments.of("SubtaskResultView", "status", "SubtaskStatus"),
            Arguments.of("ConnectionCardView", "status", "ConnectionStatusView"),
            Arguments.of("ConnectionCardView", "actionSummary", "ConnectionActionSummary"),
            Arguments.of("ConnectionStartView", "result", "ConnectionStartResult"),
            Arguments.of("LoginCardState", "screen", "LoginScreenWeight"),
            Arguments.of("LoginCardState", "unpressedReason", "LoginProviderPressFailure"),
            Arguments.of("SubtaskReportField", "state", "SubtaskReportFieldState"),
            Arguments.of("Action", "use", "LoginButtonUse"),
            Arguments.of("FinishedItem", "kind", "FinishedKindView"),
            Arguments.of("FinishedItem", "state", "FinishedStateView"),
            Arguments.of("FinishedLine", "kind", "FinishedKindView"),
            Arguments.of("FinishedLine", "state", "FinishedStateView"),
            Arguments.of("FinishedMember", "state", "FinishedStateView"),
            Arguments.of("WorkTreeItem", "kind", "WorkTreeKindView"),
            Arguments.of("WorkTreeItem", "column", "WorkTreeColumnView"),
            Arguments.of("WorkTreeNow", "wait", "WorkTreeWaitView"),
            Arguments.of("WorkTreeStep", "kind", "WorkTreeStepKindView"),
            Arguments.of("BrowserWaitView", "reason", "BrowserWaitReasonView"),
            Arguments.of("ToolsetView", "tier", "ToolsetTier"));
    }


    @ParameterizedTest(name = "{0}.{1} 칸이 공용 스키마 {2} 를 가리킨다")
    @DisplayName("Java 가 정해진 값만 내는 문자열 칸은 공용 enum 스키마를 가리킨다")
    @MethodSource("refs")
    void propertyRefersSharedEnum(String schema, String property, String shared) {
        Schema<?> owner = ReadOnlyContract.schemas().get(schema);
        Schema<?> found = owner.getProperties().get(property);

        assertThat(refName(found)).as(schema + "." + property).isEqualTo(shared);
    }


    @Test
    @DisplayName("브라우저 대기 까닭의 계약 값이 TaskCardProgress.BrowserWait 의 문자열 상수와 같다")
    void browserWaitReasonMatchesJava() {
        assertThat(values(shared("BrowserWaitReasonView"))).containsExactlyInAnyOrderElementsOf(constants(TaskCardProgress.BrowserWait.class));
    }


    @Test
    @DisplayName("연결하기 결과의 계약 값이 ConnectionStartView 의 문자열 상수와 같다")
    void connectionStartResultMatchesJava() {
        assertThat(values(shared("ConnectionStartResult"))).containsExactlyInAnyOrderElementsOf(constants(ConnectionStartView.class));
    }


    @Test
    @DisplayName("로그인 카드 단추 무게의 계약 값이 LoginCardState 의 문자열 상수와 같다")
    void loginScreenWeightMatchesJava() {
        assertThat(values(shared("LoginScreenWeight"))).containsExactlyInAnyOrderElementsOf(constants(LoginCardState.class));
    }


    @Test
    @DisplayName("로그인 값을 넣지 않은 까닭의 계약 값이 LoginCardState.RefusedReason 의 문자열 상수와 같다")
    void loginRefusedReasonMatchesJava() {
        Schema<?> reason = (Schema<?>)shared("LoginCardState").getProperties().get("refusedReason");

        assertThat(values(reason)).containsExactlyInAnyOrderElementsOf(constants(LoginCardState.RefusedReason.class));
    }


    @Test
    @DisplayName("바꾼 칸 상태의 계약 값이 저장 전에 검사하는 SubtaskReport.STATES 와 같다")
    void subtaskReportFieldStateMatchesJava() {
        assertThat(values(shared("SubtaskReportFieldState"))).containsExactlyInAnyOrderElementsOf(SubtaskReport.STATES);
    }


    private static Schema<?> shared(String schema) {
        return ReadOnlyContract.schemas().get(schema);
    }


    /** 칸이 가리키는 스키마 이름이다. null 을 함께 받는 칸은 {@code oneOf} 의 {@code $ref} 를 본다. */
    private static String refName(Schema<?> property) {
        String ref = property.get$ref();
        if (ref == null && property.getOneOf() != null) {
            ref = property.getOneOf().stream().map(Schema::get$ref).filter(Objects::nonNull).findFirst().orElse(null);
        }
        return ref == null ? null : ref.substring(ref.lastIndexOf('/') + 1);
    }


    /** 클래스에 둔 공개 문자열 상수의 값이다. 상수를 더하고 계약을 고치지 않으면 대조가 실패한다. */
    private static List<String> constants(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
            .filter(field -> field.getType() == String.class)
            .filter(field -> Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers()) && Modifier.isFinal(field.getModifiers()))
            .map(ChatWorkEnumContractTest::constantValue)
            .toList();
    }


    private static String constantValue(Field field) {
        try {
            return (String)field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }


    private static List<String> values(Schema<?> schema) {
        return schema.getEnum().stream().filter(Objects::nonNull).map(Object::toString).toList();
    }


    /**
     * 응답에 나오지 않는 서버 안의 값이다. 로그인 호스트를 벗어났다는 판정 식 표시({@code LoginStep.LEFT})는 판단을 부를 차례일 뿐이고, {@link LoginCardState}
     * 가 만들 때 {@code UNKNOWN} 으로 바꿔 카드에 나가지 않는다.
     */
    private static final List<Enum<?>> SERVER_ONLY = List.of(LoginStep.LEFT);


    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).filter(value -> !SERVER_ONLY.contains(value)).map(Enum::name).toList();
    }
}
