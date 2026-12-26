package com.bifos.assistant.connector;

import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.NOT_CHECK;
import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.READ_ONLY;
import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.READ_RISK_ONLY;
import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.VIEW_ONLY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판정 순서는 {@link ToolPolicyDecision#decide} 가 갖는다. */
class ToolPolicyDecisionTest {
    private static final Optional<ToolPolicy> READ = Optional.of(new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, null, false));
    private static final Optional<ToolPolicy> WRITE = Optional.of(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, true));


    @Test
    @DisplayName("manifest 를 읽지 못한 판정은 POLICY_UNAVAILABLE 거절이고 위험도와 승인 방식이 비어 있다")
    void policyUnavailableIsDeniedWithoutRiskAndApproval() {
        assertThat(ToolPolicyDecision.policyUnavailable())
            .isEqualTo(
                new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.POLICY_UNAVAILABLE, null, null));
    }


    @Test
    @DisplayName("연결이 READY 가 아니면 읽기 도구여도 NOT_READY 로 거절하고 위험도를 비운다")
    void connectionThatIsNotReadyIsDeniedBeforeAnythingElse() {
        for (ConnectionStatus status : new ConnectionStatus[] {ConnectionStatus.PENDING, ConnectionStatus.DISCONNECTED}) {
            assertThat(ToolPolicyDecision.decide(status, true, 2, READ, false, 2, NOT_CHECK))
                .as("연결 상태 %s", status)
                .isEqualTo(new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.NOT_READY, null, null));
        }
    }


    @Test
    @DisplayName("schema 2 에서 선언이 없는 도구는 UNDECLARED 로 거절하고 위험도를 비운다")
    void undeclaredToolOfDeclaringSchemaIsDenied() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, Optional.empty(), false, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.UNDECLARED, null, null));
    }


    @Test
    @DisplayName("등록 이름이 그 커넥터의 MCP 서버 것이 아니면 schema 1 이어도, 선언이 있어도 UNDECLARED 로 거절한다")
    void toolOfAnotherServerIsDeniedRegardlessOfSchema() {
        ToolPolicyDecision denied = new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.UNDECLARED, null, null);

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, false, 1, Optional.empty(), false, 2, NOT_CHECK))
            .isEqualTo(denied);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, false, 2, READ, false, 2, NOT_CHECK))
            .isEqualTo(denied);
    }


    @Test
    @DisplayName("schema 1 에서 선언이 없는 도구는 WRITE 와 required 로 읽어 승인 필요다")
    void undeclaredToolOfLegacySchemaNeedsApprovalAsWrite() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 1, Optional.empty(), false, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("위험도가 FINANCIAL, PURCHASE 이면 상시 허락이 있어도 RISK_NOT_OPEN 으로 거절하고 위험도와 승인 방식을 남긴다")
    void destructiveAndFinancialRiskAreDenied() {
        for (ToolRisk risk : new ToolRisk[] {ToolRisk.FINANCIAL, ToolRisk.PURCHASE}) {
            Optional<ToolPolicy> declared = Optional.of(new ToolPolicy(risk, ToolApproval.ALWAYS, null, false));

            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, 2, NOT_CHECK))
                .as("위험도 %s", risk)
                .isEqualTo(new ToolPolicyDecision(
                    ActionDecision.DENIED, ActionDenyReason.RISK_NOT_OPEN, risk, ToolApproval.ALWAYS));
        }
    }


    @Test
    @DisplayName("인자 글이 16KB 이면 받고 한 바이트 넘으면 ARGS_TOO_LARGE 로 거절한다")
    void argsOverLimitAreDeniedAndArgsAtLimitAreNot() {
        int limit = 16 * 1024;

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, limit, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE));
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, limit + 1, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.DENIED, ActionDenyReason.ARGS_TOO_LARGE, ToolRisk.READ, ToolApproval.NONE));
    }


    @Test
    @DisplayName("승인 방식이 none 이면 허용이다")
    void approvalNoneIsAllowed() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE));
    }


    @Test
    @DisplayName("승인 방식이 required 이고 상시 허락이 있으면 허용이다")
    void approvalRequiredWithGrantIsAllowed() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("선언이 상시 허락을 닫은 required 도구는 상시 허락이 있어도 승인 필요다")
    void approvalRequiredWithClosedGrantNeedsApprovalEvenWithGrant() {
        Optional<ToolPolicy> closed = Optional.of(new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, closed, true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("schema 1 에서 선언이 없는 도구는 상시 허락이 있으면 허용이다")
    void undeclaredToolOfLegacySchemaIsAllowedWithGrant() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 1, Optional.empty(), true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("승인 방식이 required 이고 상시 허락이 없으면 승인 필요다")
    void approvalRequiredWithoutGrantNeedsApproval() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, false, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("승인 방식이 always 이면 상시 허락이 있어도 승인 필요다")
    void approvalAlwaysNeedsApprovalEvenWithGrant() {
        Optional<ToolPolicy> declared = Optional.of(new ToolPolicy(ToolRisk.SENSITIVE, ToolApproval.ALWAYS, null, false));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.ALLOWED, null, ToolRisk.SENSITIVE, ToolApproval.ALWAYS));
    }


    @Test
    @DisplayName("살펴보기 트리에서는 READ 이고 none 인 도구만 허용한다")
    void readOnlyRunAllowsOnlyReadToolWithoutApproval() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, 2, READ_ONLY))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE));
    }


    @Test
    @DisplayName("예약 작업은 쓰기를 승인 방식과 관계없이 거절하고 읽기는 승인 방식과 관계없이 허용한다. 단추로 연 살펴보기는 승인 없는 쓰기를 허용한다")
    void viewOnlyRunDeniesEveryWriteAndKeepsReads() {
        for (ToolApproval approval : ToolApproval.values()) {
            for (ToolRisk risk : List.of(ToolRisk.WRITE, ToolRisk.SENSITIVE, ToolRisk.DESTRUCTIVE)) {
                var write = Optional.of(new ToolPolicy(risk, approval, null, false));
                assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, write, false, false, false, 2, VIEW_ONLY, true))
                    .as("위험도 %s, 승인 방식 %s", risk, approval)
                    .isEqualTo(new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, risk, approval));
            }
            var read = Optional.of(new ToolPolicy(ToolRisk.READ, approval, null, false));
            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, read, false, false, false, 2, VIEW_ONLY, true).decision())
                .isEqualTo(ActionDecision.ALLOWED);
        }
        var withoutApproval = Optional.of(new ToolPolicy(ToolRisk.WRITE, ToolApproval.NONE, null, false));
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, withoutApproval, false, false, false, 2, READ_ONLY, true).decision())
            .isEqualTo(ActionDecision.ALLOWED);
    }


    @Test
    @DisplayName("예약 작업에서 선언 없는 도구는 읽기인지 알 수 없어 위험도를 비우고 거절한다")
    void viewOnlyRunDeniesUndeclaredTool() {
        for (int schema : new int[] {1, 3}) {
            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, schema, Optional.empty(), false, 2, VIEW_ONLY))
                .as("schema %d", schema).isEqualTo(new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, null, null));
        }
    }


    @Test
    @DisplayName("사용자가 맡긴 예약 작업도 금융과 구매 확정은 직접 호출할 수 없다")
    void scheduledTaskDeniesClosedFinancialAndPurchaseRisks() {
        for (ToolRisk risk : List.of(ToolRisk.FINANCIAL, ToolRisk.PURCHASE)) {
            var declared = Optional.of(new ToolPolicy(risk, ToolApproval.ALWAYS, null, false));
            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, false, false, false, 2, NOT_CHECK, true)
                .denyReason()).isEqualTo(ActionDenyReason.RISK_NOT_OPEN);
        }
    }


    @Test
    @DisplayName("살펴보기 트리에서 WRITE 와 required 도구는 상시 허락이 있어도 READ_ONLY_RUN 으로 거절한다")
    void readOnlyRunDeniesWriteToolEvenWithGrant() {
        for (boolean granted : new boolean[] {false, true}) {
            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, granted, 2, READ_ONLY))
                .as("상시 허락 %s", granted)
                .isEqualTo(new ToolPolicyDecision(
                    ActionDecision.DENIED,
                    ActionDenyReason.READ_ONLY_RUN,
                    ToolRisk.WRITE,
                    ToolApproval.REQUIRED));
        }
    }


    @Test
    @DisplayName("살펴보기 트리에서 READ 라도 required 나 always 로 선언한 도구는 상시 허락이 있어도 READ_ONLY_RUN 이다")
    void readOnlyRunDeniesReadToolThatDeclaresApproval() {
        for (ToolApproval approval : new ToolApproval[] {ToolApproval.REQUIRED, ToolApproval.ALWAYS}) {
            Optional<ToolPolicy> declared = Optional.of(new ToolPolicy(ToolRisk.READ, approval, null, true));

            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, 2, READ_ONLY))
                .as("승인 방식 %s", approval)
                .isEqualTo(new ToolPolicyDecision(
                    ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, ToolRisk.READ, approval));
        }
    }


    @Test
    @DisplayName("사람이 시작하지 않은 살펴보기 트리는 READ 이고 승인 방식이 none 인 도구만 허용하고, 승인 없는 WRITE 와 승인이 필요한 READ, 선언 없는 도구는 READ_ONLY_RUN 이다")
    void unattendedCheckAllowsOnlyReadWithoutApproval() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, 2, READ_RISK_ONLY).decision())
            .isEqualTo(ActionDecision.ALLOWED);
        for (ToolRisk risk : List.of(ToolRisk.READ, ToolRisk.WRITE)) {
            for (ToolApproval approval : ToolApproval.values()) {
                if (risk == ToolRisk.READ && approval == ToolApproval.NONE) {
                    continue;
                }
                assertThat(ToolPolicyDecision.decide(
                    ConnectionStatus.READY, true, 2, Optional.of(new ToolPolicy(risk, approval, null, true)), true, 2, READ_RISK_ONLY).denyReason())
                        .as("위험도 %s, 승인 방식 %s", risk, approval)
                        .isEqualTo(ActionDenyReason.READ_ONLY_RUN);
            }
        }
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 1, Optional.empty(), true, 2, READ_RISK_ONLY).denyReason())
            .isEqualTo(ActionDenyReason.READ_ONLY_RUN);
    }


    @Test
    @DisplayName("살펴보기 트리에서 schema 1 의 선언 없는 도구는 읽기인지 알 수 없어 위험도를 비운 READ_ONLY_RUN 이다")
    void readOnlyRunDeniesUndeclaredToolOfLegacySchema() {
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 1, Optional.empty(), true, 2, READ_ONLY))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, null, null));
    }


    @Test
    @DisplayName("살펴보기 트리에서도 앞선 거절이 먼저이고 인자 크기 판정은 뒤다")
    void readOnlyRunKeepsOrderAroundOtherDenials() {
        Optional<ToolPolicy> financial = Optional.of(new ToolPolicy(ToolRisk.FINANCIAL, ToolApproval.ALWAYS, null, false));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, financial, false, 2, READ_ONLY)
            .denyReason())
                .isEqualTo(ActionDenyReason.RISK_NOT_OPEN);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, false, 16 * 1024 + 1, READ_ONLY)
            .denyReason())
                .isEqualTo(ActionDenyReason.READ_ONLY_RUN);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, 16 * 1024 + 1, READ_ONLY)
            .denyReason())
                .isEqualTo(ActionDenyReason.ARGS_TOO_LARGE);
    }


    @Test
    @DisplayName("살펴보기 트리가 아니면 READ 와 required 도구는 지금처럼 상시 허락으로 허용이다")
    void notReadOnlyRunKeepsGrantForReadToolThatDeclaresApproval() {
        Optional<ToolPolicy> declared = Optional.of(new ToolPolicy(ToolRisk.READ, ToolApproval.REQUIRED, null, true));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.REQUIRED));
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, false, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("쓰기를 허용한 살펴보기(읽기 경계 밖)는 WRITE 와 required 도구도 승인 줄 없이 허용한다")
    void writeAllowedCheckAllowsWriteToolsWithoutApprovalLine() {
        Optional<ToolPolicy> readRequired = Optional.of(new ToolPolicy(ToolRisk.READ, ToolApproval.REQUIRED, null, true));
        Optional<ToolPolicy> writeNone = Optional.of(new ToolPolicy(ToolRisk.WRITE, ToolApproval.NONE, null, false));

        for (boolean granted : new boolean[] {false, true}) {
            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, granted, 2, NOT_CHECK))
                .as("상시 허락 %s", granted)
                .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED));
        }
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, readRequired, true, 2, NOT_CHECK).decision())
            .isEqualTo(ActionDecision.ALLOWED);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, writeNone, false, 2, NOT_CHECK).decision())
            .isEqualTo(ActionDecision.ALLOWED);
    }


    @Test
    @DisplayName("쓰기를 허용해도 FINANCIAL, PURCHASE 는 RISK_NOT_OPEN 이고 큰 인자는 ARGS_TOO_LARGE 다")
    void writeAllowedCheckKeepsRiskAndArgsDenials() {
        for (ToolRisk risk : new ToolRisk[] {ToolRisk.FINANCIAL, ToolRisk.PURCHASE}) {
            Optional<ToolPolicy> declared = Optional.of(new ToolPolicy(risk, ToolApproval.ALWAYS, null, false));

            assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, 2, NOT_CHECK)
                .denyReason())
                    .as("위험도 %s", risk)
                    .isEqualTo(ActionDenyReason.RISK_NOT_OPEN);
        }
        assertThat(ToolPolicyDecision.decide(
            ConnectionStatus.READY, true, 2, WRITE, false, 16 * 1024 + 1, NOT_CHECK)
            .denyReason())
                .isEqualTo(ActionDenyReason.ARGS_TOO_LARGE);
    }


    @Test
    @DisplayName("대화 허락은 선언이 연 required 도구만 허용하고, 상시 허락을 닫은 도구도 대화 허락으로는 허용한다")
    void conversationGrantAllowsOnlyToolsThatStayInside() {
        Optional<ToolPolicy> inside = Optional.of(
            new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false, Set.of(), true));
        Optional<ToolPolicy> undeclared = Optional.of(
            new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, false, Set.of(), false));
        ToolPolicyDecision allowed = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED);
        ToolPolicyDecision needsApproval = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.WRITE, ToolApproval.REQUIRED);

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, inside, false, true, 2, NOT_CHECK))
            .isEqualTo(allowed);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, inside, true, false, 2, NOT_CHECK))
            .as("상시 허락을 닫은 도구의 남은 상시 허락")
            .isEqualTo(needsApproval);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, undeclared, false, true, 2, NOT_CHECK))
            .as("대화 허락을 선언하지 않은 도구")
            .isEqualTo(needsApproval);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 1, Optional.empty(), false, true, 2, NOT_CHECK))
            .as("도구를 선언하지 않는 schema 1 의 선언 없는 도구")
            .isEqualTo(needsApproval);
    }


    @Test
    @DisplayName("대화 허락이 있어도 금융과 되돌리기 어려운 도구는 거절이고 살펴보기 트리는 경계대로 판정한다")
    void conversationGrantDoesNotOpenClosedRisksOrCheckRuns() {
        Optional<ToolPolicy> financial = Optional.of(new ToolPolicy(ToolRisk.FINANCIAL, ToolApproval.ALWAYS, null, false));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, financial, false, true, 2, NOT_CHECK))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.DENIED, ActionDenyReason.RISK_NOT_OPEN, ToolRisk.FINANCIAL, ToolApproval.ALWAYS));
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, WRITE, false, true, 2, READ_ONLY))
            .isEqualTo(new ToolPolicyDecision(
                ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, ToolRisk.WRITE, ToolApproval.REQUIRED));
    }


    @Test
    @DisplayName("사람이 없는 실행이 attended_only 도구를 부르면 읽기 도구여도 ATTENDED_ONLY 로 거절하고 위험도를 남긴다")
    void unattendedRunDeniesAttendedOnlyToolOfAnyRisk() {
        for (ToolPolicy policy : new ToolPolicy[] {
            new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, null, false, Set.of(), false, true),
            new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, true, Set.of(), false, true)}) {
            for (ToolPolicyDecision.CheckBoundary boundary : ToolPolicyDecision.CheckBoundary.values()) {
                assertThat(ToolPolicyDecision.decide(
                    ConnectionStatus.READY, true, 2, Optional.of(policy), true, true, false, 2, boundary, true))
                        .as("위험도 %s, 경계 %s", policy.risk(), boundary)
                        .isEqualTo(new ToolPolicyDecision(
                            ActionDecision.DENIED, ActionDenyReason.ATTENDED_ONLY, policy.risk(), policy.approval()));
            }
        }
    }


    @Test
    @DisplayName("사람이 연 대화의 호출과 선언하지 않은 도구는 attended_only 판정에 걸리지 않는다")
    void attendedRunAndUndeclaredToolAreNotDeniedAsAttendedOnly() {
        Optional<ToolPolicy> attended = Optional.of(new ToolPolicy(ToolRisk.READ, ToolApproval.NONE, null, false, Set.of(), false, true));

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, attended, false, false, false, 2, NOT_CHECK, false))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE));
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, READ, false, false, false, 2, NOT_CHECK, true))
            .isEqualTo(new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE));
    }


    @Test
    @DisplayName("attended_only 거절은 NOT_READY, UNDECLARED, RISK_NOT_OPEN 뒤이고 READ_ONLY_RUN 과 인자 상한 앞이다")
    void attendedOnlyDenialKeepsOrderAroundOtherDenials() {
        Optional<ToolPolicy> attendedWrite = Optional.of(
            new ToolPolicy(ToolRisk.WRITE, ToolApproval.REQUIRED, null, true, Set.of(), false, true));
        Optional<ToolPolicy> attendedFinancial = Optional.of(
            new ToolPolicy(ToolRisk.FINANCIAL, ToolApproval.ALWAYS, null, false, Set.of(), false, true));
        int tooLarge = ToolPolicyDecision.MAX_ARGS_BYTES + 1;

        assertThat(ToolPolicyDecision.decide(ConnectionStatus.PENDING, true, 2, attendedWrite, false, false, false, 2, NOT_CHECK, true)
            .denyReason()).isEqualTo(ActionDenyReason.NOT_READY);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, false, 2, attendedWrite, false, false, false, 2, NOT_CHECK, true)
            .denyReason()).isEqualTo(ActionDenyReason.UNDECLARED);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, attendedFinancial, false, false, false, 2, NOT_CHECK, true)
            .denyReason()).isEqualTo(ActionDenyReason.RISK_NOT_OPEN);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, attendedWrite, false, false, false, 2, READ_ONLY, true)
            .denyReason()).isEqualTo(ActionDenyReason.ATTENDED_ONLY);
        assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, attendedWrite, false, false, false, tooLarge, NOT_CHECK, true)
            .denyReason()).isEqualTo(ActionDenyReason.ATTENDED_ONLY);
    }


    @Test
    @DisplayName("예약 작업에 여는 선언이 있어도 사람이 시작하지 않은 실행의 쓰기는 지금처럼 READ_ONLY_RUN 으로 거절한다")
    void scheduledWriteDeclarationAloneDoesNotOpenWrites() {
        for (ToolApproval approval : ToolApproval.values()) {
            Optional<ToolPolicy> declared = Optional.of(scheduledWrite(ToolRisk.WRITE, approval));
            for (ToolPolicyDecision.CheckBoundary boundary : List.of(VIEW_ONLY, READ_RISK_ONLY)) {
                assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, true, true, 2, boundary, true))
                    .as("승인 방식 %s, 경계 %s", approval, boundary)
                    .isEqualTo(new ToolPolicyDecision(
                        ActionDecision.DENIED, ActionDenyReason.READ_ONLY_RUN, ToolRisk.WRITE, approval));
            }
        }
    }


    @Test
    @DisplayName("결제와 주문 도구는 예약 작업에 여는 선언이 있어도 어느 실행에서나 RISK_NOT_OPEN 으로 거절한다")
    void scheduledWriteDeclarationDoesNotOpenMoney() {
        for (ToolRisk risk : List.of(ToolRisk.FINANCIAL, ToolRisk.PURCHASE)) {
            Optional<ToolPolicy> declared = Optional.of(scheduledWrite(risk, ToolApproval.ALWAYS));
            for (ToolPolicyDecision.CheckBoundary boundary : ToolPolicyDecision.CheckBoundary.values()) {
                assertThat(ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, true, true, true, 2, boundary, true)
                    .denyReason()).as("위험도 %s, 경계 %s", risk, boundary).isEqualTo(ActionDenyReason.RISK_NOT_OPEN);
            }
        }
    }


    @Test
    @DisplayName("예약 작업 발화의 호출은 열린 쓰기만 사람에게 묻고, 살펴보기 경계와 인자 상한, 선언 없는 쓰기는 거절한다")
    void scheduledRunAsksOnlyForOpenedWrites() {
        for (ToolApproval approval : ToolApproval.values()) {
            Optional<ToolPolicy> declared = Optional.of(scheduledWrite(ToolRisk.WRITE, approval));
            assertThat(scheduledRun(declared, 2, VIEW_ONLY))
                .isEqualTo(new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.WRITE, approval));
            assertThat(scheduledRun(declared, ToolPolicyDecision.MAX_ARGS_BYTES + 1, VIEW_ONLY).denyReason()).isEqualTo(ActionDenyReason.ARGS_TOO_LARGE);
            assertThat(scheduledRun(declared, 2, READ_RISK_ONLY).denyReason()).isEqualTo(ActionDenyReason.READ_ONLY_RUN);
        }
        assertThat(scheduledRun(Optional.of(new ToolPolicy(ToolRisk.WRITE, ToolApproval.NONE, null, true)), 2, VIEW_ONLY).denyReason())
            .isEqualTo(ActionDenyReason.READ_ONLY_RUN);
        assertThat(scheduledRun(READ, 2, VIEW_ONLY).decision()).isEqualTo(ActionDecision.ALLOWED);
    }


    @Test
    @DisplayName("선언이 잘못 붙어 있어도 결제, 구매, 되돌리기 어려운 도구, 민감한 도구는 예약 작업 발화에서 사람에게 묻지도 않는다")
    void scheduledRunNeverAsksForClosedRisks() {
        for (ToolRisk risk : List.of(ToolRisk.FINANCIAL, ToolRisk.PURCHASE, ToolRisk.DESTRUCTIVE, ToolRisk.SENSITIVE)) {
            assertThat(scheduledRun(Optional.of(scheduledWrite(risk, ToolApproval.NONE)), 2, VIEW_ONLY).decision()).as("위험도 %s", risk)
                .isEqualTo(ActionDecision.DENIED);
        }
    }


    @Test
    @DisplayName("켜 둔 허용은 사람에게 물을 호출만 통과시키고 거절은 바꾸지 못한다")
    void scheduledGrantCannotTurnDenialIntoAllowed() {
        ToolPolicyDecision asked = scheduledRun(Optional.of(scheduledWrite(ToolRisk.WRITE, ToolApproval.NONE)), 2, VIEW_ONLY);
        assertThat(asked.allowedByScheduledGrant().decision()).isEqualTo(ActionDecision.ALLOWED);

        ToolPolicyDecision denied = scheduledRun(Optional.of(scheduledWrite(ToolRisk.PURCHASE, ToolApproval.ALWAYS)), 2, VIEW_ONLY);
        assertThatThrownBy(denied::allowedByScheduledGrant).isInstanceOf(IllegalStateException.class);
    }


    private static ToolPolicyDecision scheduledRun(Optional<ToolPolicy> declared, int argsBytes, ToolPolicyDecision.CheckBoundary boundary) {
        return ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, declared, false, false, false, argsBytes, boundary, true)
            .forScheduledRun(declared, argsBytes, boundary);
    }


    private static ToolPolicy scheduledWrite(ToolRisk risk, ToolApproval approval) {
        return new ToolPolicy(risk, approval, null, true, Set.of(), true, false, false, false, Set.of(),
            new ConnectorScheduledWrite("메모 {count}개를 옮기려고 해요", "subjects", "note_ids", "restore_notes"));
    }
}
