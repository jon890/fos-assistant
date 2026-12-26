package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.orchestration.trace.domain.type.NativeResultStatus;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.skill.usage.domain.type.SkillUseSource;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 엔티티에 {@code @Enumerated} 로 저장되는 enum 의 상수 이름과 위치를 고정한다.
 *
 * <p>상수 이름은 DB 에 저장된다. 이름을 바꾸거나 빼려면 마이그레이션을 함께 판단한다.
 * 패키지 이름은 저장되지 않으므로 {@code domain.type} 으로 옮겨도 저장 값은 같다.
 * 저장 enum 에 값을 더한 변경을 로컬 빠른 검사의 구조 규칙 단계({@code archTest})에서 잡도록 태그를 단다.
 */
@Tag("architecture")
class StoredEnumNamesTest {

    private static final Map<Class<? extends Enum<?>>, List<String>> STORED_ENUMS = Map.ofEntries(
        Map.entry(CostMode.class, List.of("SUBSCRIPTION", "API")),
        Map.entry(CredentialScope.class, List.of("SHARED_HOUSEHOLD", "DEDICATED")),
        Map.entry(AgentVisibility.class, List.of("PRIVATE", "GROUP")),
        Map.entry(MessageRole.class, List.of("USER", "ASSISTANT", "SYSTEM")),
        Map.entry(ConversationPurpose.class, List.of("CHAT", "CHECK", "ROOM", "CHECK_RUN")),
        Map.entry(NativeResultStatus.class, List.of("SUCCEEDED", "FAILED")),
        Map.entry(SkillUseSource.class, List.of("COMMAND", "MODEL")),
        Map.entry(BindingStatus.class, List.of("PENDING", "READY")),
        Map.entry(UserRole.class, List.of("ADMIN", "MEMBER")),
        Map.entry(ExecutionStatus.class, List.of("RUNNING", "SUCCEEDED", "FAILED", "CANCELLED")),
        Map.entry(QuotaScope.class, List.of("SHARED", "EVALUATION", "PERSONAL")),
        Map.entry(ModelTier.class, List.of("INSTANT", "MEDIUM", "HIGH", "EXTRA_HIGH", "PRO")),
        Map.entry(
            ExecutionEventType.class,
            List.of(
                "RUN_STARTED",
                "RUN_COMPLETED",
                "RUN_CANCELLED",
                "RUN_FAILED",
                "TOOL_STARTED",
                "TOOL_COMPLETED",
                "SUBAGENT_STARTED",
                "SUBAGENT_COMPLETED",
                "PROVIDER_SWITCHED",
                "INTENT_JUDGED",
                "MODEL_CALL",
                "MODEL_TURN_END",
                "LOGIN_KEPT",
                "INSTRUCTIONS_SENT",
                "CONTINUED_FROM",
                "STOPPED_FROM",
                "CARRIED_MESSAGE")),
        Map.entry(CheckTrigger.class, List.of("MANUAL", "SCHEDULED", "EVENT", "BRIEFING", "KNOWLEDGE_SEED", "MEMORY_ORGANIZE", "TASK_SUGGEST", "PROFILE_SEED", "WATCH")),
        Map.entry(CheckStatus.class, List.of("RUNNING", "SUCCEEDED", "FAILED", "STOPPED")),
        Map.entry(CheckOutcome.class, List.of("FINDINGS", "NOTHING_NEW", "INVALID_RESULT")),
        Map.entry(
            CheckInvalidReason.class,
            List.of("EMPTY_ANSWER", "NO_BLOCK", "NOT_JSON", "BAD_VERSION", "BAD_OUTCOME")),
        Map.entry(FindingKind.class, List.of("NEW", "REFERENCE")),
        Map.entry(FindingReason.class, List.of("NO_SOURCE", "NOT_IN_EVENT")),
        Map.entry(
            FeedbackEventType.class,
            List.of(
                "SURFACED",
                "ACCEPTED",
                "DISMISSED",
                "POSTPONED",
                "EDITED",
                "APPROVED",
                "REJECTED",
                "EXECUTION_SUCCEEDED",
                "EXECUTION_FAILED",
                "MARKED_IRRELEVANT",
                "MARKED_WRONG",
                "MAINTENANCE_PROPOSED",
                "MAINTENANCE_CONFIRMED",
                "MAINTENANCE_DENIED",
                "MAINTENANCE_APPLIED",
                "SHOWN",
                "OPENED",
                "ACTED",
                "RESTORED")),
        Map.entry(
            FeedbackSubjectType.class,
            List.of(
                "FOLLOW_UP",
                "MEMORY",
                "CONNECTOR_ACTION",
                "CHECK",
                "CHECK_FINDING",
                "AUTONOMY_DECISION",
                "ATTENTION_ITEM",
                "TASK_CATALOG_STOP",
                "TASK_CATALOG_BASIS",
                "FOLLOW_UP_CONFIRM",
                "FOLLOW_UP_STARTED")),
        Map.entry(FeedbackActor.class, List.of("USER", "AGENT", "SYSTEM")),
        Map.entry(SiteNoticeKind.class, List.of("KEEP", "TERMS")),
        Map.entry(PurchaseStage.class, List.of("LOGIN", "ITEM", "ORDER_SHEET", "PAY_CARD", "PAID")),
        Map.entry(WorkLogKind.class, List.of("WRITE", "SEND", "BROWSER", "SHELL", "SECRET")),
        Map.entry(WorkLogResult.class, List.of("DONE", "FAILED", "UNKNOWN")));


    @Test
    @DisplayName("저장되는 enum 의 상수 이름이 순서까지 옮기기 전과 같다")
    void constantNamesAreUnchanged() {
        STORED_ENUMS.forEach((type, expected) -> {
            List<String> actual = Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
            assertThat(actual).as(type.getSimpleName()).containsExactlyElementsOf(expected);
        });
    }


    @Test
    @DisplayName("저장되는 enum 은 모두 domain.type 패키지에 있다")
    void storedEnumsLiveInDomainType() {
        List<String> misplaced = STORED_ENUMS.keySet().stream()
            .filter(type -> !type.getPackageName().endsWith(".domain.type"))
            .map(Class::getSimpleName)
            .sorted()
            .toList();

        assertThat(misplaced).as("domain.type 밖에 있는 타입").isEmpty();
    }
}
