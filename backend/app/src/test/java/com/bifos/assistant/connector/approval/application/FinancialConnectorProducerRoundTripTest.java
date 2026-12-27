package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.connector.financial.application.ConnectorExecutionTicket;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.testsupport.MysqlCase;
import java.time.Duration;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.Map;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;

/** 실제 DB 권한과 Spring claim HTTP, source Python, SDK bundle, mock 목적지를 왕복한다. */
class FinancialConnectorProducerRoundTripTest extends FinancialConnectorTestBase {
    @Autowired
    ConnectorExecutionTicket tickets;
    @Autowired
    ConnectorActionService publicApproval;
    @Autowired
    ConnectorPolicyService publicPolicy;

    @Autowired
    TextCipher cipher;
    @Autowired
    ConnectorActionResultSource resultSource;
    @Autowired
    ConnectorFinancialSummaries summaries;
    @Autowired
    QuietHoursService quietHours;


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @ParameterizedTest
    @DisplayName("실제 claim과 기동 정리가 같은 사용자 잠금에서 기다려도 미소비일 때만 실패로 끝낸다")
    @ValueSource(booleans = {false, true})
    void serializesClaimAndSweepOnDatabaseLocks(boolean claimFirst) throws Exception {
        var requested = request();
        tx().executeWithoutResult(status -> actions.findByPublicIdForUpdate(requested.actionId()).orElseThrow().beginExecution(now));
        String ticket = tickets.issue(requested.actionId());
        var snapshot = ConnectorExecutionSnapshot.open(action(requested), contents.findById(action(requested).id()).orElseThrow(), cipher, digest);
        var execution = new ConnectorApprovedExecution(ticket,
            snapshot.executionArgsJson(), snapshot.executionArgsSha256());
        var locked = new CountDownLatch(1);
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            int turn = calls.incrementAndGet();
            if (turn == 2) {
                waiting.countDown();
            }
            jdbc.queryForObject("select id from app_user where id = ? for update", Long.class, user.id());
            if (turn == 1) {
                locked.countDown();
                assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return users.findById(user.id());
        }).when(users).findByIdForUpdate(user.id());
        Callable<Object> claiming = () -> client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", execution);
        Callable<Object> sweeping = () -> publicApproval.markInterrupted(now);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(claimFirst ? claiming : sweeping);
            try {
                assertThat(locked.await(15, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(claimFirst ? sweeping : claiming);
                try {
                    assertThat(waiting.await(15, TimeUnit.SECONDS)).isTrue();
                    assertThat(second.isDone()).isFalse();
                } finally {
                    resume.countDown();
                }
                first.get(20, TimeUnit.SECONDS);
                second.get(20, TimeUnit.SECONDS);
            } finally {
                resume.countDown();
            }
        }
        assertThat(action(requested).status()).isEqualTo(claimFirst ? ActionStatus.UNKNOWN : ActionStatus.FAILED);
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt() != null).isEqualTo(claimFirst);
        assertThat(counters().path("financial").intValue()).isEqualTo(claimFirst ? 1 : 0);
    }


    @ParameterizedTest
    @DisplayName("ticket 발급 전후의 미소비 실행을 실패로 정리하고 같은 의도의 새 승인을 허용한다")
    @ValueSource(booleans = {false, true})
    void interruptedUnclaimedActionAllowsNewApproval(boolean issued) {
        var requested = request();
        tx().executeWithoutResult(status -> actions.findByPublicIdForUpdate(requested.actionId()).orElseThrow().beginExecution(now));
        String ticket = issued ? tickets.issue(requested.actionId()) : null;
        var snapshot = ConnectorExecutionSnapshot.open(action(requested), contents.findById(action(requested).id()).orElseThrow(), cipher, digest);
        publicApproval.markInterrupted(now);
        assertThat(action(requested).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action(requested).errorCode()).isEqualTo("unavailable");
        assertThat(publicApproval.markInterrupted(now)).isZero();
        if (issued) {
            var row = contents.findById(action(requested).id()).orElseThrow();
            assertThat(client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order",
                new ConnectorApprovedExecution(ticket,
                    snapshot.executionArgsJson(), row.executionArgsSha256()))
                .ok()).isFalse();
        }
        assertThatThrownBy(() -> tickets.issue(requested.actionId())).isInstanceOf(ApiException.class);
        assertThat(action(request()).status()).isEqualTo(ActionStatus.PENDING);
        assertThat(counters().path("financial").intValue()).isZero();
    }


    @ParameterizedTest
    @DisplayName("실행 응답을 잃거나 상세 없는 unavailable을 받으면 claim 소비 여부로 끝낸다")
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void settlesLostResponseAndUnavailableUsingClaim(boolean consumed, boolean lost) {
        var requested = request();
        doAnswer(invocation -> {
            if (consumed) {
                sent = invocation.getArgument(3);
                assertThat(client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent).ok()).isTrue();
            }
            if (lost) {
                throw new IllegalStateException("test response lost");
            }
            return CallResult.failure(ConnectorCallError.UNAVAILABLE);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status())
            .isEqualTo(consumed ? ActionStatus.UNKNOWN : ActionStatus.FAILED);
        assertThat(counters().path("financial").intValue()).isEqualTo(consumed ? 1 : 0);
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @ParameterizedTest
    @DisplayName("claim과 정리가 겹쳐도 먼저 커밋한 쪽에 따라 미전송만 실패가 된다")
    @ValueSource(booleans = {false, true})
    void overlapsExecutionAndSweepWithoutReopeningClaim(boolean claimFirst) throws Exception {
        var requested = request();
        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            CallResult result = claimFirst
                ? client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent) : null;
            reached.countDown();
            assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
            return claimFirst ? result : client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var executing = executor.submit(() -> approval.approve(user, requested.actionId()));
            try {
                assertThat(reached.await(15, TimeUnit.SECONDS)).isTrue();
                publicApproval.markStale(now.plusSeconds(1), now.plusSeconds(2));
                assertThat(action(requested).status()).isEqualTo(claimFirst ? ActionStatus.UNKNOWN : ActionStatus.FAILED);
            } finally {
                resume.countDown();
            }
            assertThat(executing.get(20, TimeUnit.SECONDS).status()).isEqualTo(claimFirst ? ActionStatus.UNKNOWN : ActionStatus.FAILED);
        }
        assertThat(counters().path("financial").intValue()).isEqualTo(claimFirst ? 1 : 0);
    }


    @Test
    @DisplayName("실제 claim은 금융 POST를 한 번 보내고 재호출은 보내지 않는다")
    void actualClaimSendsOneFinancialPostAndReplaySendsNone() throws Exception {
        var requested = request();
        var result = approval.approve(user, requested.actionId());
        assertThat(result.status()).as("목적지 관측=%s, ticket 전달=%s, 오류=%s", counters(), sent != null, action(requested).errorCode()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(action(requested).resultText()).contains("new-official-id");
        assertThat(action(requested).argsKeyId()).isNotNull();
        assertThat(action(requested).storedArgsJson().text()).startsWith("v1.").doesNotContain("\"symbol\"");
        assertThat(action(requested).resultKeyId()).isNotNull();
        assertThat(action(requested).storedResultText()).startsWith("v1.").doesNotContain("new-official-id");
        var row = contents.findById(action(requested).id()).orElseThrow();
        assertThat(row.ticketId()).isNotNull();
        assertThat(row.consumedAt()).isEqualTo(now);
        assertThat(row.ticketExpiresAt()).isEqualTo(now.plusSeconds(60));
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        assertThat(counters().path("auth").intValue()).isEqualTo(2);
        assertThat(counters().path("execute").intValue()).isEqualTo(1);
        assertThat(counters().path("deletes").intValue()).isZero();
        assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(ApiException.class);
        var replay = client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent);
        assertThat(replay.ok()).isFalse();
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        assertThatThrownBy(() -> tickets.issue(requested.actionId())).isInstanceOf(ApiException.class);
    }


    @ParameterizedTest
    @DisplayName("불확실한 결과는 재시도 없이 UNKNOWN으로 남는다")
    @ValueSource(strings = {"429", "500", "timeout", "malformed", "400-unknown"})
    void uncertainResultsRemainUnknownWithoutAutomaticRetry(String mode) {
        configureMode(mode);
        var requested = request();
        var result = approval.approve(user, requested.actionId());
        assertThat(result.status()).isEqualTo(ActionStatus.UNKNOWN);
        if ("400-unknown".equals(mode)) {
            var stored = action(requested);
            assertThat(stored.resultText()).contains("TOSSINVEST_OUTCOME_UNKNOWN", "bad-request");
            assertThat(resultSource.resultsFor(stored.conversationId(), user.id(), List.of(requested.actionId().toString())))
                .singleElement().satisfies(delivery -> assertThat(delivery.input())
                    .contains("<external-data>", "bad-request", "</external-data>"));
        }
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNotNull();
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        assertThat(counters().path("execute").intValue()).isEqualTo(1);
        assertThat(counters().path("deletes").intValue()).isZero();
        assertThatThrownBy(this::request).isInstanceOf(ApiException.class);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
    }


    @Test
    @DisplayName("지원하는 거절 응답은 재시도 없이 FAILED로 남는다")
    void officialRejectionIsFailedWithoutRetry() {
        configureMode("400");
        var requested = request();
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        assertThat(counters().path("execute").intValue()).isEqualTo(1);
    }


    @Test
    @DisplayName("고액 거절 이유를 외부 글로 전하고 같은 주문의 새 카드에 고액 동의를 표시한다")
    void highValueRejectionAllowsNewApprovalWithVisibleConsent() {
        configureMode("high-value");
        var request = request();
        assertThat(approval.approve(user, request.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        var rejected = action(request);
        assertThat(rejected.resultText()).contains("TOSSINVEST_ORDER_REJECTED", "confirm-high-value-required");
        assertThat(resultSource.resultsFor(rejected.conversationId(), user.id(), List.of(request.actionId().toString())))
            .singleElement().satisfies(delivery -> {
                assertThat(delivery.input()).contains("<external-data>", "고액 동의가 필요해요", "</external-data>");
                assertThat(delivery.notice()).doesNotContain("고액 동의가 필요해요");
            });
        var consent = ((ObjectNode)JSON.readTree(ARGS)).put("confirmHighValueOrder", true);
        var next = producer.request(profile, session, session, UUID.randomUUID().toString(),
            "mcp__tossinvest__create_order", "create_order", consent.toString(), Duration.ZERO);
        assertThat(summaries.displays(user, List.of(next.actionId())).get(next.actionId()).notices())
            .anySatisfy(notice -> assertThat(notice.text()).contains("1억원 이상 주문 동의"));
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        configureMode("ok");
        assertThat(approval.approve(user, next.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(JSON.readTree(sent.argsJson()).path("confirmHighValueOrder").booleanValue()).isTrue();
    }


    @Test
    @DisplayName("바뀐 선언은 전송 전에 거부된다")
    void changedManifestRejectsBeforeTransmission() {
        var requested = request();
        control("manifest-change", Map.of());
        assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(RuntimeException.class);
        assertThat(action(requested).status()).isEqualTo(ActionStatus.PENDING);
        assertThat(counters().path("financial").intValue()).isZero();
        assertThat(counters().path("execute").intValue()).isZero();
    }


    @Test
    @DisplayName("실행 도구를 직접 부른 공개 정책 호출은 금융 실행 차단을 유지한다")
    void publicHookKeepsDirectExecutionToolClosed() {
        var blocked = publicPolicy.decide(profile, session, session, "public", "mcp__tossinvest__create_order", "create_order", ARGS);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.actionId()).isNull();
        assertThat(counters().path("prepare").intValue()).isZero();
        assertThat(counters().path("execute").intValue()).isZero();
        assertThat(counters().path("financial").intValue()).isZero();
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("동시 승인은 금융 요청을 한 번만 실행한다")
    void concurrentApprovalExecutesOnlyOnce() throws Exception {
        var requested = request();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Boolean> call = () -> {
                try {
                    return approval.approve(user, requested.actionId()).status() == ActionStatus.SUCCEEDED;
                } catch (ApiException ignored) {
                    return false;
                }
            };
            var first = executor.submit(call);
            var second = executor.submit(call);
            assertThat(first.get(20, TimeUnit.SECONDS) ^ second.get(20, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
        assertThat(counters().path("execute").intValue()).isEqualTo(1);
    }


    @ParameterizedTest
    @DisplayName("실행 직전 바뀐 바인딩과 꺼진 에이전트는 support 또는 claim에서 금융 전송과 ticket 소비 전에 거부된다")
    @ValueSource(strings = {"revision", "agent-disabled"})
    void changedAuthorityBeforeExecutionIsRejectedWithZeroFinancialRequests(String change) {
        var requested = request();
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            if ("revision".equals(change)) {
                tx().executeWithoutResult(status -> bindings.findById(bindingId).orElseThrow().pending(now.plusSeconds(1)));
            } else {
                jdbc.update("update agent set enabled = false where id = (select agent_id from agent_connector_binding where id = ?)", bindingId);
            }
            return client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(counters().path("financial").intValue()).isZero();
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNull();
    }


    @ParameterizedTest
    @DisplayName("손상된 wire는 claim과 금융 목적지에 도달하지 못한다")
    @ValueSource(strings = {"missing", "extra", "number", "sha", "scope"})
    void malformedWireCannotReachClaimOrFinancialDestination(String change) {
        var requested = request();
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            ObjectNode args = (ObjectNode)JSON.readTree(sent.argsJson());
            switch (change) {
                case "missing" -> args.remove("quantity");
                case "extra" -> args.put("unknown", "value");
                case "number" -> args.put("quantity", 2);
                case "scope" -> args.put("account_seq", "8");
                default -> {
                }
            }
            var answer = post(pluginUrl + "/api/connectors/tossinvest/execute", Map.of("profile", profile,
                "hermes_tool", "mcp__tossinvest__create_order", "args", args, "values", FIELD_VALUES, "execution", Map.of("v", 1,
                    "protocol", "approval-claim-v2", "ticket", sent.ticket(), "argsJson", sent.argsJson(),
                    "argsSha256", "sha".equals(change) ? "0".repeat(64) : sent.argsSha256())),
                properties.dashboardToken());
            // 손상된 wire는 Python 처리기가 실패로 답해야 한다. 승인 상태는 그 거절을 받은 것으로 정산한다.
            assertThat(answer.path("ok").asBoolean(false)).as("plugin 응답=%s", answer).isFalse();
            assertThat(answer.path("detail").isString()).as("plugin 응답=%s", answer).isTrue();
            return CallResult.failure(ConnectorCallError.INVALID_INPUT);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNull();
        assertThat(counters().path("financial").intValue()).isZero();
        assertThat(counters().path("deletes").intValue()).isZero();
    }


    @Test
    @DisplayName("만료된 claim은 금융 요청을 보내지 않는다")
    void claimExpirationHasZeroFinancialRequests() {
        var requested = request();
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            clock.set(now.plusSeconds(61));
            return client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNull();
        assertThat(counters().path("financial").intValue()).isZero();
    }


    @Test
    @DisplayName("결과 저장 실패 뒤에도 이미 실행한 금융 요청은 재전송하지 않는다")
    void resultSaveFailureDoesNotRepeatCommittedClaimOrFinancialRequest() {
        var requested = request();
        jdbc.execute("alter table connector_action add constraint producer_result_failure check (user_id <> "
            + user.id() + " or status <> 'SUCCEEDED')");
        try {
            assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(RuntimeException.class);
            assertThat(action(requested).status()).isEqualTo(ActionStatus.EXECUTING);
            assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNotNull();
            assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(RuntimeException.class);
            assertThat(counters().path("financial").intValue()).isEqualTo(1);
            assertThat(counters().path("execute").intValue()).isEqualTo(1);
        } finally {
            dropCheck("connector_action", "producer_result_failure");
        }
    }


    @Test
    @DisplayName("다른 사용자의 승인은 금융 줄을 찾지 못하고 실행하지 않는다")
    void otherUserCannotApproveFinancialAction() {
        var requested = request();
        var other = tx().execute(status -> users.saveAndFlush(AppUser.of(UUID.randomUUID() + "@example.test", "다른 사람", 1L,
            UserRole.MEMBER)));
        var stranger = new CurrentUser(other.id(), other.email(), "다른 사람", 1L, UserRole.MEMBER);
        assertThatThrownBy(() -> approval.approve(stranger, requested.actionId())).isInstanceOf(ApiException.class);
        assertRejectedBeforeTransmission(requested.actionId());
    }


    @ParameterizedTest
    @DisplayName("요청 뒤 바뀐 권한 맥락은 승인 전에 거부된다")
    @ValueSource(strings = {"desired-disabled", "disconnected", "profile", "owner", "agent-disabled", "user-not-allowed"})
    void changedAuthorityAfterRequestIsRejectedBeforeTransmission(String change) {
        var requested = request();
        switch (change) {
            case "desired-disabled" -> jdbc.update("update agent_connector_binding set desired_enabled = false where id = ?", bindingId);
            case "user-not-allowed" -> jdbc.update("update allowed_person set enabled = false where email = ?", user.email());
            case "agent-disabled" -> jdbc.update("update agent set enabled = false where id = (select agent_id from agent_connector_binding where id = ?)", bindingId);
            case "disconnected" -> tx().executeWithoutResult(status -> connections.findById(connectionId).orElseThrow().disconnected(now.plusSeconds(1)));
            case "profile" -> jdbc.update("update agent set hermes_profile = ? where id = (select agent_id from agent_connector_binding where id = ?)",
                profile + "-moved", bindingId);
            default -> {
                var other = tx().execute(status -> users.saveAndFlush(AppUser.of(UUID.randomUUID() + "@example.test", "새 주인", 1L,
                    UserRole.MEMBER)));
                jdbc.update("update agent set owner_user_id = ? where id = (select agent_id from agent_connector_binding where id = ?)",
                    other.id(), bindingId);
            }
        }
        // 옮긴 profile은 Hermes 상태 조회에서, 나머지는 잠금 아래 재검증에서 거부된다.
        try {
            assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(RuntimeException.class);
            assertRejectedBeforeTransmission(requested.actionId());
        } finally {
            if ("user-not-allowed".equals(change)) {
                jdbc.update("update allowed_person set enabled = true where email = ?", user.email());
            }
        }
    }


    @Test
    @DisplayName("snapshot 없는 금융 줄은 승인해도 실행하지 않는다")
    void financialActionWithoutSnapshotIsNotExecuted() {
        var requested = request();
        jdbc.update("delete from connector_action_execution where action_id = ?", action(requested).id());
        assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(ApiException.class);
        assertRejectedBeforeTransmission(requested.actionId());
    }


    @Test
    @DisplayName("암호화하지 않은 snapshot은 승인해도 실행하지 않는다")
    void plaintextSnapshotIsNotExecuted() {
        var requested = request();
        jdbc.update("update connector_action_execution set content_key_id = null where action_id = ?", action(requested).id());
        assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(ApiException.class);
        assertRejectedBeforeTransmission(requested.actionId());
    }


    @Test
    @DisplayName("암호화하지 않은 승인 인자는 금융 실행과 claim 전에 거절한다")
    void rejectsFinancialArgumentsWithoutDataKey() {
        var requested = request();
        jdbc.update("update connector_action set args_key_id = null, args_json = ? where id = ?", ARGS, action(requested).id());
        assertThatThrownBy(() -> approval.approve(user, requested.actionId())).isInstanceOf(ApiException.class);
        assertRejectedBeforeTransmission(requested.actionId());
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("같은 의도의 동시 준비는 PENDING 한 줄만 남긴다")
    void concurrentSameIntentRequestsLeaveOnePending() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Boolean> call = () -> {
                try {
                    request();
                    return true;
                } catch (ApiException ignored) {
                    return false;
                }
            };
            var first = executor.submit(call);
            var second = executor.submit(call);
            assertThat(first.get(20, TimeUnit.SECONDS) ^ second.get(20, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status = 'PENDING'",
            Long.class, user.id())).isEqualTo(1);
        assertThat(counters().path("financial").intValue()).isZero();
    }


    @Test
    @DisplayName("claim 직전에 생긴 같은 의도의 UNKNOWN은 ticket 소비와 금융 전송을 막는다")
    void claimRejectsSameIntentUnknownCreatedAfterApproval() {
        var earlier = request();
        // REJECTED 같은 의도는 새 준비를 막지 않는다.
        Long earlierId = action(earlier).id();
        jdbc.update("update connector_action set status = 'REJECTED' where id = ?", earlierId);
        var requested = request();
        doAnswer(invocation -> {
            sent = invocation.getArgument(3);
            jdbc.update("update connector_action set status = 'UNKNOWN' where id = ?", earlierId);
            return client.executeApproved(profile, "tossinvest", "mcp__tossinvest__create_order", sent);
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(contents.findById(action(requested).id()).orElseThrow().consumedAt()).isNull();
        assertThat(counters().path("financial").intValue()).isZero();
        assertThat(counters().path("deletes").intValue()).isZero();
    }


    @Test
    @DisplayName("조용한 시간에 도는 아침 브리핑이 승인 카드를 만들면 승인 요청 알림을 목록에 남긴다. 앞에서는 알림을 만들지 않았다")
    void briefingApprovalKeepsNoticeDuringQuietHours() {
        // 플러그인 프로세스가 실제 시각을 쓰므로 시계를 옮기지 않고 지금을 조용한 시간으로 정한다
        var local = clock.instant().atZone(ZoneId.of("Asia/Seoul")).toLocalTime().truncatedTo(ChronoUnit.MINUTES);
        quietHours.change(user, true, local.minusHours(1).toString(), local.plusHours(1).toString());
        Long checkId = checkTree(true);
        jdbc.update("update proactive_check set trigger_type = 'BRIEFING' where id = ?", checkId);
        try {
            assertThat(request().actionId()).isNotNull();
            assertThat(jdbc.queryForObject("select count(*) from notification where user_id = ? and kind = 'APPROVAL_REQUESTED'"
                + " and deliver_after is null", Long.class, user.id())).isEqualTo(1);
        } finally {
            jdbc.update("delete from notification where user_id = ?", user.id());
            checks.deleteById(checkId);
        }
    }


    private void assertRejectedBeforeTransmission(UUID actionId) {
        var action = actions.findByPublicId(actionId).orElseThrow();
        assertThat(action.status()).isEqualTo(ActionStatus.PENDING);
        contents.findById(action.id()).ifPresent(row -> assertThat(row.ticketId()).isNull());
        assertThat(counters().path("execute").intValue()).isZero();
        assertThat(counters().path("financial").intValue()).isZero();
        assertThat(counters().path("deletes").intValue()).isZero();
    }


    private void configureMode(String mode) {
        String sha = client.readCatalog().getFirst().executionGuardManifestSha256();
        control("configure", Map.of("profile", profile, "mode", mode, "guard", Map.of("v", 1,
            "protocol", "approval-claim-v2", "bindingId", bindingId.toString(), "connectionId", connectionId.toString(),
            "connectionUpdatedAt", connectionRevision.toString(), "manifestSha256", sha)));
    }
}
