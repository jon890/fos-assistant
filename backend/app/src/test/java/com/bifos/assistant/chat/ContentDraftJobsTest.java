package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.MysqlCase;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.Date;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.dao.TransientDataAccessException;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.infra.repository.WorkLogRepository;
import java.time.Clock;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSaveRequestView;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftJob;
import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftJobStatus;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** 원고 저장 줄과 시작, jobId 예약, worker 허가를 실제 Spring 트랜잭션과 저장소로 확인한다. */
class ContentDraftJobsTest extends ContentDraftJobFixture {
    @Autowired
    private ConnectorWorkLogs workLogs;
    @Autowired
    private WorkLogRepository workLogRows;


    @Test
    @DisplayName("작업 기록을 남기지 못하면 원고 저장을 시작하지 않고 승인 줄은 기다리는 채로, job 은 미리보기 상태로 남는다")
    void doesNotStartSaveWithoutWorkLog() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        Object writer = ReflectionTestUtils.getField(workLogs, "writer");
        OwnedTextCipher broken = Mockito.mock(OwnedTextCipher.class);
        when(broken.enabled()).thenReturn(true);
        when(broken.seal(any(), Mockito.anyString(), Mockito.anyString())).thenThrow(new IllegalStateException("data key"));
        ReflectionTestUtils.setField(workLogs, "writer", new WorkLogWriter(workLogRows, broken, Clock.systemUTC()));
        try {
            assertThatThrownBy(() -> saveStart.start(owner, request.actionId()))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONNECTOR_UNAVAILABLE));
        } finally {
            ReflectionTestUtils.setField(workLogs, "writer", writer);
        }
        assertThat(actionRows.findByPublicId(request.actionId()).orElseThrow().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.PREVIEW_READY);
        assertThat(starter.started()).as("기록하지 못한 저장은 시작을 보내지 않는다").isEmpty();
        assertThat(workLogCount(request.actionId())).isZero();
    }


    @Test
    @DisplayName("저장 도구는 승인 카드를 기다리지 않고 바로 한 번 시작하고 작업 기록을 남기며, 같은 snapshot 을 다시 불러도 또 시작하지 않는다")
    void startsSaveWithoutApprovalAndOnlyOnce() {
        UUID snapshotId = preview();

        var saved = saveStart.save(owner, origin.id(), snapshotId);
        var again = saveStart.save(owner, origin.id(), snapshotId);

        assertThat(saved.status()).isEqualTo(ContentDraftJobStatus.SAVING);
        assertThat(saved.jobId()).isNotNull();
        assertThat(again).isEqualTo(saved);
        assertThat(starter.started()).hasSize(1);
        assertThat(actionRows.findAll()).singleElement().satisfies(row -> assertThat(row.status()).isEqualTo(ActionStatus.EXECUTING));
        assertThat(workLogCount(saved.actionId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from decision_feedback_event where user_id = ?", Long.class, owner.id()))
            .as("사람이 승인하지 않았으므로 승인 피드백이 없다").isZero();
    }


    @Test
    @DisplayName("같은 snapshot 의 저장을 동시에 불러도 시작은 한 번이고 모두 같은 저장 줄을 돌려준다")
    void startsOnceForConcurrentSaves() throws Exception {
        UUID snapshotId = preview();
        var results = new ArrayList<ContentDraftSaveRequestView>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var pending = List.of(1, 2, 3).stream().map(i -> pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return saveStart.save(owner, origin.id(), snapshotId);
            })).toList();
            start.countDown();
            for (var future : pending) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
        }
        assertThat(results).extracting(ContentDraftSaveRequestView::actionId).containsOnly(results.getFirst().actionId());
        assertThat(starter.started()).hasSize(1);
        assertThat(actionRows.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("시작하지 못해 남은 저장 줄은 같은 snapshot 을 다시 부르면 그 줄로 시작한다")
    void retriesLeftoverRowOnNextCall() {
        UUID snapshotId = preview();
        var leftover = saves.requestSave(owner, origin.id(), snapshotId);

        var saved = saveStart.save(owner, origin.id(), snapshotId);

        assertThat(saved.actionId()).isEqualTo(leftover.actionId());
        assertThat(saved.status()).isEqualTo(ContentDraftJobStatus.SAVING);
        assertThat(starter.started()).hasSize(1);
    }


    /** 공유 컨텍스트라 다른 테스트의 줄이 있어 이 승인 줄의 키로만 센다. */
    private long workLogCount(UUID actionId) {
        return jdbc.queryForObject("select count(*) from work_log where source_key = ?", Long.class, "connector-card:" + actionId);
    }


    @Test
    @DisplayName("늦은 terminal 조회는 UNKNOWN job을 해소하고 UNKNOWN 승인 줄과 시작 횟수는 보존한다")
    void resolvesUnknownJobWithoutRestartingUnknownAction() {
        starter.answer(call -> {
            throw new IllegalStateException("응답 유실");
        });
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        saveStart.start(owner, request.actionId());
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "succeeded", true));
        var view = jobQueries.refresh(owner, conversation.id(), draftId, snapshotId);
        assertThat(view.status()).isEqualTo(ContentDraftJobStatus.SUCCEEDED);
        assertThat(view.saveClicked()).isTrue();
        assertThat(actionRows.findByPublicId(request.actionId()).orElseThrow().status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(starter.started()).hasSize(1);
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, snapshotId).status()).isEqualTo(ContentDraftJobStatus.SUCCEEDED);
        Mockito.verify(compiler, Mockito.times(1)).status(any(), any(), any());
    }


    @Test
    @DisplayName("저장 결과가 UNKNOWN 으로 남은 원고의 새 snapshot 저장은 막고 같은 snapshot 재요청은 기존 job 을 돌려준다")
    void blocksNewSnapshotWhileUnknownRemains() {
        starter.answer(call -> {
            throw new IllegalStateException("응답 유실");
        });
        UUID first = preview();
        var request = saves.requestSave(owner, origin.id(), first);
        saveStart.start(owner, request.actionId());
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.UNKNOWN);
        drafts.revise(owner, conversation.id(), draftId, 1, inputDraft("수정", true));
        UUID second = snapshots.preview(owner, conversation.id(), draftId, 2, binding.id(), origin.id()).snapshotId();
        code(() -> saves.requestSave(owner, origin.id(), second), ErrorCode.CONTENT_DRAFT_RESULT_UNKNOWN);
        assertThat(jobRows.count()).isEqualTo(1);
        assertThat(actionRows.count()).isEqualTo(1);
        assertThat(saves.requestSave(owner, origin.id(), first).actionId()).isEqualTo(request.actionId());
    }


    @Test
    @DisplayName("결과 조회로 UNKNOWN 이 풀리면 새 snapshot 저장을 다시 받는다")
    void allowsNewSnapshotAfterUnknownResolved() {
        starter.answer(call -> {
            throw new IllegalStateException("응답 유실");
        });
        UUID first = preview();
        var request = saves.requestSave(owner, origin.id(), first);
        saveStart.start(owner, request.actionId());
        drafts.revise(owner, conversation.id(), draftId, 1, inputDraft("수정", true));
        UUID second = snapshots.preview(owner, conversation.id(), draftId, 2, binding.id(), origin.id()).snapshotId();
        code(() -> saves.requestSave(owner, origin.id(), second), ErrorCode.CONTENT_DRAFT_RESULT_UNKNOWN);
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "succeeded", true));
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, first).status()).isEqualTo(ContentDraftJobStatus.SUCCEEDED);
        var next = saves.requestSave(owner, origin.id(), second);
        assertThat(next.snapshotId()).isEqualTo(second);
        assertThat(jobRows.count()).isEqualTo(2);
    }


    @Test
    @DisplayName("다른 원고의 UNKNOWN 과 닫힌 UNKNOWN 은 새 snapshot 저장을 막지 않는다")
    void doesNotBlockForOtherDraftOrClosedUnknown() {
        starter.answer(call -> {
            throw new IllegalStateException("응답 유실");
        });
        UUID first = preview();
        var request = saves.requestSave(owner, origin.id(), first);
        saveStart.start(owner, request.actionId());
        drafts.revise(owner, conversation.id(), draftId, 1, inputDraft("수정", true));
        UUID second = snapshots.preview(owner, conversation.id(), draftId, 2, binding.id(), origin.id()).snapshotId();
        // 다른 원고는 같은 대화·연결이어도 막히지 않는다.
        UUID otherDraft = drafts.create(owner, conversation.id(), inputDraft("다른 원고", true)).draft().draftId();
        UUID other = snapshots.preview(owner, conversation.id(), otherDraft, 1, binding.id(), origin.id()).snapshotId();
        assertThat(saves.requestSave(owner, origin.id(), other).snapshotId()).isEqualTo(other);
        // 기한이 지나 닫힌 UNKNOWN 은 다시 조회하지 않으므로 막지 않는다.
        var closed = jobRows.findAll().stream().filter(j -> j.status() == ContentDraftJobStatus.UNKNOWN).findFirst().orElseThrow();
        closed.close(ContentDraftJob.EXPIRED, Instant.now());
        jobRows.saveAndFlush(closed);
        assertThat(saves.requestSave(owner, origin.id(), second).snapshotId()).isEqualTo(second);
    }


    @Test
    @DisplayName("정상 접수 뒤 조회가 succeeded를 읽으면 job과 EXECUTING 승인 줄이 SUCCEEDED가 된다")
    void succeedsActionAfterAcceptedStartAndSucceededStatus() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.EXECUTING);
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "succeeded", true));
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, snapshotId).status()).isEqualTo(ContentDraftJobStatus.SUCCEEDED);
        assertThat(actionRows.findByPublicId(request.actionId()).orElseThrow().status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(starter.started()).hasSize(1);
    }


    @Test
    @DisplayName("정상 접수 뒤 클릭 전 failed를 읽으면 job과 EXECUTING 승인 줄이 FAILED가 된다")
    void failsActionAfterAcceptedStartAndFailedStatusBeforeClick() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.EXECUTING);
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "failed", false));
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, snapshotId).status()).isEqualTo(ContentDraftJobStatus.FAILED);
        assertThat(actionRows.findByPublicId(request.actionId()).orElseThrow().status()).isEqualTo(ActionStatus.FAILED);
    }


    @Test
    @DisplayName("worker 가 알린 실패 사유 코드를 job 에 보관하고 다음 조회에서 사유가 없으면 비운다")
    void keepsWorkerErrorReason() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        saveStart.start(owner, request.actionId());
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "failed", false)
            .put("error_code", "editor_failed").put("error_reason", "title_cursor_covered"));
        var view = jobQueries.refresh(owner, conversation.id(), draftId, snapshotId);
        assertThat(view.status()).isEqualTo(ContentDraftJobStatus.FAILED);
        assertThat(view.errorCode()).isEqualTo("editor_failed");
        assertThat(view.errorReason()).isEqualTo("title_cursor_covered");
        assertThat(jobRows.findAll().getFirst().errorReason()).isEqualTo("title_cursor_covered");
    }


    @Test
    @DisplayName("조회 timeout과 stamp 변조는 안전한 오류로 끝나고 기존 job 상태를 FAILED로 바꾸지 않는다")
    void preservesJobOnLookupFailureAndStampTampering() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        saveStart.start(owner, request.actionId());
        when(compiler.status(any(), any(), any())).thenThrow(new ApiException(ErrorCode.CONTENT_DRAFT_JOB_UNAVAILABLE, "unavailable"));
        code(() -> jobQueries.refresh(owner, conversation.id(), draftId, snapshotId), ErrorCode.CONTENT_DRAFT_JOB_UNAVAILABLE);
        doAnswer(call -> statusAnswer(call.getArgument(2), "succeeded", true).put("job_id", UUID.randomUUID().toString()))
            .when(compiler).status(any(), any(), any());
        code(() -> jobQueries.refresh(owner, conversation.id(), draftId, snapshotId), ErrorCode.CONTENT_DRAFT_JOB_UNAVAILABLE);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.SAVING);
        assertThat(starter.started()).hasSize(1);
    }


    @Test
    @DisplayName("조회 도중 사용자 권한이 철회되면 원격 terminal을 기록하지 않는다")
    void rejectsRemoteTerminalAfterRevocation() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        saveStart.start(owner, request.actionId());
        when(compiler.status(any(), any(), any())).thenAnswer(call -> {
            personAccess.setEnabled(person.id(), false);
            return statusAnswer(call.getArgument(2), "succeeded", true);
        });
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, snapshotId).status()).isEqualTo(ContentDraftJobStatus.SAVING);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.SAVING);
    }


    @Test
    @DisplayName("다른 사용자의 저장 요청·승인·조회는 404이고 기존 행과 시작 횟수는 바뀌지 않는다")
    void rejectsForeignAccessWithoutChangingRows() throws Exception {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        var other = user();
        code(() -> saves.requestSave(other, origin.id(), snapshotId), ErrorCode.CONVERSATION_NOT_FOUND);
        code(() -> saveStart.start(other, request.actionId()), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        code(() -> approvals.approve(other, request.actionId(), null), ErrorCode.CONNECTOR_ACTION_NOT_FOUND);
        code(() -> jobQueries.refresh(other, conversation.id(), draftId, snapshotId), ErrorCode.CONVERSATION_NOT_FOUND);
        code(() -> jobQueries.list(other, conversation.id(), null, 20), ErrorCode.CONVERSATION_NOT_FOUND);
        code(() -> jobQueries.list(other, conversation.id(), snapshotId, 20), ErrorCode.CONVERSATION_NOT_FOUND);
        Instant now = Instant.now();
        String token = Jwts.builder().subject(other.email()).issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret"
                .getBytes(StandardCharsets.UTF_8)))
            .compact();
        var http = HttpRequest.newBuilder(URI.create("http://localhost:" + port
            + "/api/v1/connector-actions/" + request.actionId() + "/approve"))
            .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(HttpClient.newHttpClient().send(http, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
        assertThat(actionRows.count()).isEqualTo(1);
        assertThat(actionRows.findAll().getFirst().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(jobRows.count()).isEqualTo(1);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.PREVIEW_READY);
        assertThat(jobRows.findAll().getFirst().jobId()).isNull();
        assertThat(starter.started()).isEmpty();
    }


    @Test
    @DisplayName("같은 snapshot의 반복·동시 저장 요청은 상시 허락 없는 승인 줄 하나와 job 하나만 만든다")
    void createsOneApprovalLinePerSnapshotForRepeatedAndConcurrentRequests() throws Exception {
        UUID snapshotId = preview();
        var results = new ArrayList<ContentDraftSaveRequestView>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var pending = List.of(1, 2, 3).stream().map(i -> pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return saves.requestSave(owner, origin.id(), snapshotId);
            })).toList();
            start.countDown();
            for (var future : pending) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
        }
        assertThat(results).extracting(ContentDraftSaveRequestView::actionId).containsOnly(results.getFirst().actionId());
        assertThat(results).allSatisfy(view -> {
            assertThat(view.jobId()).isNull();
            assertThat(view.status()).isEqualTo(ContentDraftJobStatus.PREVIEW_READY);
        });
        assertThat(actionRows.count()).isEqualTo(1);
        assertThat(jobRows.count()).isEqualTo(1);
        var action = actionRows.findAll().getFirst();
        assertThat(action.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(action.toolName()).isEqualTo("save_draft");
        assertThat(action.argsJson()).isEqualTo("{\"snapshotId\":\"" + snapshotId + "\"}");
        var card = approvals.listForConversation(owner, conversation.id()).getFirst();
        assertThat(card.grantAllowed()).isFalse();
        assertThat(card.hiddenArgs()).isFalse();
        assertThat(saves.requestSave(owner, origin.id(), snapshotId).actionId()).isEqualTo(results.getFirst().actionId());
        assertThat(actionRows.findAll().getFirst().status()).isEqualTo(ActionStatus.PENDING);
    }


    @Test
    @DisplayName("배포 전에 남은 원고 줄을 일반 승인 경로로 승인하면 선언 없는 도구로 보고 정책 막음(policy_denied)으로 실행 없이 거절한다")
    void refusesContentLineOnGenericApprovalWithoutExecution() {
        var request = saves.requestSave(owner, origin.id(), preview());
        var view = approvals.approve(owner, request.actionId(), null);
        assertThat(view.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(view.errorCode()).isEqualTo("policy_denied");
        verify(catalog, never()).execute(any(), any(), any(), any());
        assertThat(starter.started()).isEmpty();
    }


    @Test
    @DisplayName("catalog의 일시 장애는 승인과 job을 대기 상태로 보존한다")
    void preservesPendingApprovalDuringCatalogFailure() {
        var request = saves.requestSave(owner, origin.id(), preview());
        catalog(true);
        when(catalog.readCatalog()).thenThrow(new TransientDataAccessResourceException("synthetic"));
        assertThatThrownBy(() -> saveStart.start(owner, request.actionId()))
            .isInstanceOf(TransientDataAccessException.class);
        assertThat(actionRows.findAll().getFirst().status()).isEqualTo(ActionStatus.PENDING);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.PREVIEW_READY);
        assertThat(starter.started()).isEmpty();
    }


    @Test
    @DisplayName("요청 뒤 원고 저장 도구가 선언에서 빠지면 정책 막음(policy_denied)으로 실행 없이 거절하고 job 오류 코드는 그대로 not_executable 이다")
    void refusesWithPolicyDeniedWhenSaveToolIsUndeclared() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        catalog(true, false);

        var view = saveStart.start(owner, request.actionId());

        assertThat(view.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(view.errorCode()).isEqualTo("policy_denied");
        assertThat(jobRows.findAll().getFirst().errorCode()).isEqualTo("not_executable");
        assertThat(starter.started()).isEmpty();
    }


    @Test
    @DisplayName("catalog가 시작을 선언하지 않으면 승인 줄을 실행 없이 거절하고 snapshot은 STALE이다")
    void refusesWithoutStartWhenCapabilityIsNotDeclared() {
        catalog(false);
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        var view = saveStart.start(owner, request.actionId());
        assertThat(view.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(view.errorCode()).isEqualTo("not_executable");
        assertThat(starter.started()).isEmpty();
        var job = jobRows.findAll().getFirst();
        assertThat(job.status()).isEqualTo(ContentDraftJobStatus.STALE);
        assertThat(job.jobId()).isNull();
        assertThat(saves.requestSave(owner, origin.id(), snapshotId).status()).isEqualTo(ContentDraftJobStatus.STALE);
        assertThat(actionRows.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("원고 저장 승인 인자를 복호화하지 못하면 jobId 예약과 worker 시작을 하지 않는다")
    void refusesUnreadableSaveArgumentsBeforeStartingWorker() {
        var request = saves.requestSave(owner, origin.id(), preview());
        var action = actionRows.findByPublicId(request.actionId()).orElseThrow();
        assertThat(action.argsKeyId()).isNotNull();
        jdbc.update("update connector_action set args_json = ? where id = ?", "손상된 암호문", action.id());
        var view = saveStart.start(owner, request.actionId());
        assertThat(view.status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(view.errorCode()).isEqualTo("not_executable");
        assertThat(starter.started()).isEmpty();
        assertThat(jobRows.findAll().getFirst().jobId()).isNull();
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("동시 승인은 jobId 하나를 예약하고 시작을 한 번만 보내며 재요청은 같은 job을 돌려준다")
    void reservesOneJobAndStartsOnceUnderConcurrentApproval() throws Exception {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        var outcomes = new ArrayList<String>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var pending = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    return saveStart.start(owner, request.actionId()).status().name();
                } catch (ApiException ex) {
                    return ex.code().name();
                }
            })).toList();
            start.countDown();
            for (var future : pending) {
                outcomes.add(future.get(20, TimeUnit.SECONDS));
            }
        }
        assertThat(outcomes).containsExactlyInAnyOrder("EXECUTING", "CONNECTOR_ACTION_NOT_PENDING");
        assertThat(starter.started()).hasSize(1);
        var job = jobRows.findAll().getFirst();
        assertThat(job.status()).isEqualTo(ContentDraftJobStatus.SAVING);
        assertThat(job.jobId()).isEqualTo(starter.started().getFirst().jobId().toString());
        assertThat(job.approvedBy()).isEqualTo(owner.id());
        var snapshot = starter.started().getFirst().snapshot();
        assertThat(snapshot.path("snapshotHash").stringValue()).isEqualTo(snapshotRows.findAll().getFirst().snapshotHash());
        assertThat(starter.started().getFirst().profile()).isEqualTo(binding.agent().hermesProfile());
        var again = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(again.jobId().toString()).isEqualTo(job.jobId());
        when(compiler.status(any(), any(), any())).thenAnswer(call -> statusAnswer(call.getArgument(2), "running", false));
        assertThat(jobQueries.refresh(owner, conversation.id(), draftId, snapshotId).status()).isEqualTo(ContentDraftJobStatus.SAVING);
        code(() -> saveStart.start(owner, request.actionId()), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        assertThat(starter.started()).hasSize(1);
        // 실행 중인 원고 저장 줄이 있는 동안 기존 연결 해제는 거절하고 바인딩 판을 그대로 둔다.
        var before = bindings.findById(binding.id()).orElseThrow().updatedAt();
        code(() -> bindingService.unbind(owner, binding.agent().code(), CONNECTOR), ErrorCode.CONNECTOR_ACTION_EXECUTING);
        assertThat(bindings.findById(binding.id()).orElseThrow().updatedAt()).isEqualTo(before);
    }


    @Test
    @DisplayName("시작 응답을 잃으면 UNKNOWN으로 두고 다시 요청·승인해도 시작을 더 보내지 않는다")
    void keepsUnknownWithoutRestartWhenStartAnswerIsLost() {
        starter.answer(call -> {
            throw new IllegalStateException("synthetic timeout");
        });
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.UNKNOWN);
        assertThat(saves.requestSave(owner, origin.id(), snapshotId).status()).isEqualTo(ContentDraftJobStatus.UNKNOWN);
        code(() -> saveStart.start(owner, request.actionId()), ErrorCode.CONNECTOR_ACTION_NOT_PENDING);
        assertThat(starter.started()).hasSize(1);
        assertThat(actionRows.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("worker가 시작 전에 거절하면 FAILED이고 같은 snapshot으로 다시 시작하지 않는다")
    void failsWithoutRestartWhenWorkerRejectsBeforeStart() {
        starter.answer(call -> Optional.of("NAVER_BLOG_BUSY"));
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        var job = jobRows.findAll().getFirst();
        assertThat(job.status()).isEqualTo(ContentDraftJobStatus.FAILED);
        assertThat(job.errorCode()).isEqualTo("NAVER_BLOG_BUSY");
        assertThat(saves.requestSave(owner, origin.id(), snapshotId).status()).isEqualTo(ContentDraftJobStatus.FAILED);
        assertThat(starter.started()).hasSize(1);
    }


    @Test
    @DisplayName("요청 뒤 원고 revision이 바뀌거나 사진이 삭제되면 승인은 실행 없이 STALE로 끝나고 승인 줄의 까닭은 draft_stale 이다")
    void refusesApprovalAfterRevisionChangeOrPhotoDeletion() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        drafts.revise(owner, conversation.id(), draftId, 1, inputDraft("수정", true));
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(jobRows.findAll().getFirst().status()).isEqualTo(ContentDraftJobStatus.STALE);
        assertThat(jobRows.findAll().getFirst().errorCode()).isEqualTo("CONTENT_DRAFT_STALE");
        // 원고가 바뀐 승인은 실행하지 못한 승인이 아니라 보드에 남지 않는다(work-tree 설계 「끝난 승인 줄의 자리」)
        assertThat(actionRows.findByPublicId(request.actionId()).orElseThrow().errorCode()).isEqualTo("draft_stale");
        snapshotRows.deleteAll();
        actionRows.deleteAll();
        UUID second = snapshots.preview(owner, conversation.id(), draftId, 2, binding.id(), origin.id()).snapshotId();
        var next = saves.requestSave(owner, origin.id(), second);
        attachmentCleaner.delete(photo, NOW);
        assertThat(saveStart.start(owner, next.actionId()).status()).isEqualTo(ActionStatus.REJECTED);
        assertThat(starter.started()).isEmpty();
        assertThat(workLogCount(next.actionId())).as("거절은 작업 기록을 남기기 전에 정해져 줄이 없다").isZero();
    }


    @Test
    @DisplayName("worker 허가는 시작과 저장을 각각 한 번만 주고 manifest 밖 사진 위치를 거절한다")
    void authorizesStartPhotoAndSaveExactlyOnce() {
        String ticket = approved();
        forbidden(() -> authorizer.authorize(ticket, "save", null));
        forbidden(() -> authorizer.authorize(ticket, "photo", 0));
        authorizer.authorize(ticket, "start", null);
        forbidden(() -> authorizer.authorize(ticket, "start", null));
        authorizer.authorize(ticket, "photo", 0);
        authorizer.authorize(ticket, "photo", 1);
        forbidden(() -> authorizer.authorize(ticket, "photo", 2));
        authorizer.authorize(ticket, "save", null);
        forbidden(() -> authorizer.authorize(ticket, "save", null));
        forbidden(() -> authorizer.authorize(ticket, "photo", 0));
        var job = jobRows.findAll().getFirst();
        assertThat(job.startClaimedAt()).isNotNull();
        assertThat(job.saveClaimedAt()).isNotNull();
        code(() -> authorizer.authorize(ticket, "photo", null), ErrorCode.VALIDATION_FAILED);
        code(() -> authorizer.authorize(ticket, "save", 0), ErrorCode.VALIDATION_FAILED);
        code(() -> authorizer.authorize(ticket + "x", "save", null), ErrorCode.UNAUTHENTICATED);
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("사용자 끄기·에이전트 비활성·origin 취소가 먼저 커밋되면 저장 허가는 거절되고 claim은 비어 있다")
    void rejectsSaveAfterRevocationCommittedFirst() {
        String ticket = approved();
        authorizer.authorize(ticket, "start", null);
        personAccess.setEnabled(person.id(), false);
        forbidden(() -> authorizer.authorize(ticket, "save", null));
        personAccess.setEnabled(person.id(), true);
        setAgentEnabled(false);
        forbidden(() -> authorizer.authorize(ticket, "save", null));
        setAgentEnabled(true);
        recorder.cancel(executions.findById(origin.id()).orElseThrow());
        forbidden(() -> authorizer.authorize(ticket, "save", null));
        assertThat(jobRows.findAll().getFirst().saveClaimedAt()).isNull();
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("관리자 비활성이 에이전트 잠금을 쥐면 저장 허가는 커밋을 기다린 뒤 거절한다")
    void waitsForAgentAdminRevocation() throws Exception {
        String ticket = approved();
        authorizer.authorize(ticket, "start", null);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                setAgentEnabled(false);
                agents.flush();
                held.countDown();
                await(release);
            }));
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
            var claim = pool.submit(() -> outcome(() -> authorizer.authorize(ticket, "save", null)));
            try {
                Thread.sleep(300);
                assertThat(claim.isDone()).isFalse();
            } finally {
                release.countDown();
            }
            writer.get(10, TimeUnit.SECONDS);
            assertThat(claim.get(10, TimeUnit.SECONDS)).isEqualTo("FORBIDDEN");
        }
        assertThat(jobRows.findAll().getFirst().saveClaimedAt()).isNull();
    }


    private void setAgentEnabled(boolean enabled) {
        agentAdmin.update(binding.agent().code(), new AgentUpdateCommand(
            enabled, AgentVisibility.PRIVATE, null, null, null));
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("실행 취소가 행 잠금을 쥔 동안 저장 허가는 기다렸다가 커밋을 보고 거절하고 rollback이면 허가한다")
    void waitsForHeldCancelThenFollowsItsOutcome() throws Exception {
        String ticket = approved();
        authorizer.authorize(ticket, "start", null);
        assertThat(heldCancel(ticket, false)).isEqualTo("FORBIDDEN");
        jdbc.update("update agent_execution set status='RUNNING', finished_at=null where id=?", origin.id());
        assertThat(heldCancel(ticket, true)).isEqualTo("ALLOWED");
        assertThat(jobRows.findAll().getFirst().saveClaimedAt()).isNotNull();
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("사용자 끄기가 허용 목록 행을 쥔 동안 저장 허가는 기다렸다가 끄기 커밋을 보고 거절한다")
    void waitsForHeldDisableThenRejects() throws Exception {
        String ticket = approved();
        authorizer.authorize(ticket, "start", null);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                personAccess.setEnabled(person.id(), false);
                people.flush();
                held.countDown();
                await(release);
            }));
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
            var claim = pool.submit(() -> outcome(() -> authorizer.authorize(ticket, "save", null)));
            Thread.sleep(300);
            assertThat(claim.isDone()).isFalse();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            assertThat(claim.get(10, TimeUnit.SECONDS)).isEqualTo("FORBIDDEN");
        }
        assertThat(jobRows.findAll().getFirst().saveClaimedAt()).isNull();
    }


    @Test
    @DisplayName("실제 HTTP는 JWT 없이 정확한 경로에 닿고 위조 ticket은 401, 유효 ticket은 허가만 돌려준다")
    void authorizesOverHttpWithoutUserJwt() throws Exception {
        String ticket = approved();
        // 서명의 첫 글자를 원래와 다른 글자로 바꿔, 발급한 값이 무엇이든 서명이 달라지게 한다
        int signatureStart = ticket.indexOf('.') + 1;
        var tampered = new StringBuilder(ticket);
        tampered.setCharAt(signatureStart, ticket.charAt(signatureStart) == 'A' ? 'B' : 'A');
        var forged = post("{\"ticket\":\"" + tampered + "\",\"stage\":\"start\"}");
        assertThat(forged.statusCode()).isEqualTo(401);
        assertThat(forged.body()).doesNotContain(ticket, "비밀");
        assertThat(post("{\"ticket\":\"" + ticket + "\",\"stage\":\"start\",\"x\":1}").statusCode()).isEqualTo(400);
        var allowed = post("{\"ticket\":\"" + ticket + "\",\"stage\":\"start\"}");
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(json.readTree(allowed.body())).isEqualTo(json.readTree("{\"allowed\":true}"));
        var again = post("{\"ticket\":\"" + ticket + "\",\"stage\":\"start\"}");
        assertThat(again.statusCode()).isEqualTo(403);
        assertThat(again.body()).doesNotContain(ticket, "비밀");
    }


    @Test
    @DisplayName("원래 대화의 job 목록은 cursor로 한 페이지씩 보관 상태만 돌려준다")
    void pagesStoredJobsWithSnapshotCursor() {
        UUID snapshotId = preview();
        saves.requestSave(owner, origin.id(), snapshotId);
        var page = jobQueries.list(owner, conversation.id(), null, 20);
        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.snapshotId()).isEqualTo(snapshotId);
            assertThat(item.draftId()).isEqualTo(draftId);
            assertThat(item.revision()).isEqualTo(1);
        });
        assertThat(page.nextBeforeSnapshotId()).isNull();
        assertThat(jobQueries.list(owner, conversation.id(), snapshotId, 20).items()).isEmpty();
        code(() -> jobQueries.list(owner, conversation.id(), UUID.randomUUID(), 20), ErrorCode.CONVERSATION_NOT_FOUND);
        code(() -> jobQueries.list(owner, conversation.id(), null, 21), ErrorCode.VALIDATION_FAILED);
        code(() -> jobQueries.refresh(owner, conversation.id(), UUID.randomUUID(), snapshotId), ErrorCode.CONVERSATION_NOT_FOUND);
    }


    private String approved() {
        UUID snapshotId = preview();
        var request = saves.requestSave(owner, origin.id(), snapshotId);
        assertThat(saveStart.start(owner, request.actionId()).status()).isEqualTo(ActionStatus.EXECUTING);
        return starter.started().getLast().ticket();
    }


    private String heldCancel(String ticket, boolean rollback) throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                recorder.cancel(executions.findById(origin.id()).orElseThrow());
                executions.flush();
                held.countDown();
                await(release);
                if (rollback) {
                    status.setRollbackOnly();
                }
            }));
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
            var claim = pool.submit(() -> outcome(() -> authorizer.authorize(ticket, "save", null)));
            Thread.sleep(300);
            assertThat(claim.isDone()).isFalse();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            return claim.get(10, TimeUnit.SECONDS);
        }
    }


    private HttpResponse<String> post(String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/content-draft-jobs/authorize"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return InternalResponseContract.check(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private static String outcome(Runnable action) {
        try {
            action.run();
            return "ALLOWED";
        } catch (ApiException ex) {
            return ex.code().name();
        }
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private static void forbidden(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FORBIDDEN));
    }
}
