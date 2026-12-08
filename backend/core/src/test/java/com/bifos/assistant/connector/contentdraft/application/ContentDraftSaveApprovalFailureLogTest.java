package com.bifos.assistant.connector.contentdraft.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.StoppedSubtaskActions;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.contentdraft.application.ContentDraftSnapshots;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSnapshotInput;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftBindingAccess;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftJob;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftSnapshot;
import com.bifos.assistant.chat.contentdraft.infra.ContentDraftSnapshotRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.contentdraft.application.dto.ContentDraftSaveTicketPayload;
import com.bifos.assistant.connector.contentdraft.application.dto.PreparedContentDraftApproval;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.LogCapture;
import java.lang.reflect.Constructor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

/** 원고 저장 시작을 준비하다 실패한 까닭이 로그에 남는지 본다. 승인 흐름 전체는 통합 검사가 본다. */
class ContentDraftSaveApprovalFailureLogTest {
    private static final String SECRET = "SYNTHETIC_DRAFT_BODY_5521";


    @Test
    @DisplayName("시작을 보내기 전 준비가 실패하면 승인 번호와 예외 종류를 WARN 으로 남기고 메시지는 남기지 않는다")
    @SuppressWarnings("unchecked")
    void logsPreparationFailureWithActionIdAndKind() throws Exception {
        ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
        ContentDraftSnapshotRepository snapshotRows = mock(ContentDraftSnapshotRepository.class);
        ChatContentMutationCoordinator mutations = mock(ChatContentMutationCoordinator.class);
        ContentDraftSaveTicket tickets = mock(ContentDraftSaveTicket.class);
        ContentDraftSaveApproval approval = new ContentDraftSaveApproval(actions, snapshotRows, mock(ContentDraftSnapshots.class),
            mock(ContentDraftBindingAccess.class), mock(ConnectorCatalogCache.class), mutations, mock(ContentDraftJobLocks.class), tickets,
            mock(ObjectProvider.class), mock(DecisionFeedbackRecorder.class), mock(ApplicationEventPublisher.class),
            mock(NotificationService.class), mock(ConversationNotices.class), mock(PlatformTransactionManager.class),
            mock(ConnectorApprovalBrowser.class), mock(ObjectProvider.class), Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC),
            mock(ConnectorWorkLogs.class), mock(StoppedSubtaskActions.class));
        UUID actionId = UUID.randomUUID();
        when(mutations.run(any(), any(), any())).thenReturn(reserved());
        when(tickets.issue(any(), any())).thenThrow(new IllegalStateException(SECRET));
        ConnectorAction action = mock(ConnectorAction.class);
        ContentDraftSnapshot snapshot = mock(ContentDraftSnapshot.class);
        when(snapshot.job()).thenReturn(mock(ContentDraftJob.class));
        when(actions.findByPublicIdForUpdate(actionId)).thenReturn(Optional.of(action));
        when(snapshotRows.lockById(5L)).thenReturn(Optional.of(snapshot));
        when(actions.save(action)).thenReturn(action);
        var prepared = new PreparedContentDraftApproval(actionId, 5L, UUID.randomUUID(), 6L, 7L, List.of(), null, null, true);

        try (LogCapture logs = LogCapture.of(ContentDraftSaveApproval.class)) {
            approval.approvePrepared(new CurrentUser(1L, "user@example.test", "사용자", 1L, UserRole.MEMBER), prepared);

            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .contains("actionId=" + actionId, "kind=IllegalStateException")
                .doesNotContain(SECRET);
        }
    }


    /** 예약 결과는 비공개 record 라 생성자를 직접 부른다. 준비 단계는 ticket 발급에서 실패하므로 안의 값은 쓰지 않는다. */
    private static Object reserved() throws ReflectiveOperationException {
        Class<?> type = Class.forName(ContentDraftSaveApproval.class.getName() + "$Reserved");
        Constructor<?> constructor = type.getDeclaredConstructor(UUID.class, ContentDraftSnapshotInput.class, ContentDraftSaveTicketPayload.class);
        constructor.setAccessible(true);
        return constructor.newInstance(UUID.randomUUID(), mock(ContentDraftSnapshotInput.class), mock(ContentDraftSaveTicketPayload.class));
    }
}
