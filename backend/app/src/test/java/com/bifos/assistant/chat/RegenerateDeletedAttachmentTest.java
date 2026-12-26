package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** 보관 기간이 지나 사라진 사진은 다시 시도 Hermes 입력에 넣지 않는다. */
@BackendIntegrationTest
class RegenerateDeletedAttachmentTest {
    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesToolsetClient attachmentTools;


    @BeforeEach
    void enableOriginalInspectionTool() {
        Mockito.when(attachmentTools.readEnabled(ArgumentMatchers.any(), ArgumentMatchers.any()))
            .thenReturn(List.of("fos-assistant", "fos-attachments"));
    }


    @Autowired
    ChatService chat;
    /** 결과물 폴더 단락의 문구는 {@code ArtifactTest} 가 글자 그대로 견준다. 여기서는 그 단락을 받아 쓴다. */
    @Autowired
    ArtifactService artifactService;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatAttachmentRepository attachments;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    HermesRunsClient hermes;


    @BeforeEach
    void setUp() {
        stub().reset();
        attachments.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        // 검사 트랜잭션 안에서 지운다. Hibernate 는 넣기를 지우기보다 먼저 내보내므로,
        // 앞 검사가 남긴 같은 code 의 에이전트와 부딪히지 않게 지우기를 먼저 내보낸다
        users.flush();
    }


    @Test
    @DisplayName("지워진 사진은 다시 시도 Hermes 입력에서 뺀다")
    @Transactional
    void dropsRemovedImagesFromRegenerationHermesInput() {
        CurrentUser dad = member();
        stub().willReturnInOrder(
            new HermesRunResult("first", "session", "failed", "", null, null, "failed", TokenUsage.empty()),
            HermesRunResult.of("again", "session", "completed", "새 답", "m", "p", TokenUsage.empty()));

        Long conversationId = room(dad);
        assertThatThrownBy(() -> chat.send(dad, conversationId, "사진을 설명해 줘", "dad"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_RUN_FAILED));
        var question = messages.findByConversationIdOrderByIdAsc(conversationId).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .findFirst()
            .orElseThrow();
        ChatAttachment attachment = attachments.save(ChatAttachment.of(
            conversationId,
            dad.id(),
            "지운.png",
            "image/png",
            1,
            Instant.now().plusSeconds(1)));
        attachment.nameStoredFile(attachment.id() + ".png");
        attachments.save(attachment);
        attachments.attachToMessageAtPosition(question.id(), conversationId, attachment.id(), 0);
        attachment = attachments.findById(attachment.id()).orElseThrow();
        attachment.markDeleted(Instant.now());
        attachments.save(attachment);

        chat.retryQuestion(dad, conversationId, event -> {
        });

        assertThat(stub().received()).hasSize(2);
        // 삭제된 참조도 복원해 원본을 볼 수 없는 이유를 명시한다.
        assertThat(stub().received().get(1).input())
            .contains("attachment_id=" + attachment.id(), "[보관 종료]", "판독 실패")
            .endsWith("사진을 설명해 줘");
    }


    @Test
    @DisplayName("중간 사진을 지워도 다시 시도 입력은 position 순서와 비어 있는 순번을 지킨다")
    @Transactional
    void regenerationKeepsPositionOrderAndOrdinalGapAfterMiddlePhotoDeletion() {
        CurrentUser dad = member();
        stub().willReturnInOrder(
            new HermesRunResult("first", "session", "failed", "", null, null, "failed", TokenUsage.empty()),
            HermesRunResult.of("again", "session", "completed", "새 답", "m", "p", TokenUsage.empty()));
        Long conversationId = room(dad);
        assertThatThrownBy(() -> chat.send(dad, conversationId, "사진을 설명해 줘", "dad"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_RUN_FAILED));
        var question = messages.findByConversationIdOrderByIdAsc(conversationId).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .findFirst()
            .orElseThrow();

        ChatAttachment firstPhoto = createAttachment(conversationId, dad, "first.png");
        ChatAttachment middlePhoto = createAttachment(conversationId, dad, "middle.png");
        ChatAttachment lastPhoto = createAttachment(conversationId, dad, "last.png");
        attachments.attachToMessageAtPosition(question.id(), conversationId, lastPhoto.id(), 0);
        attachments.attachToMessageAtPosition(question.id(), conversationId, middlePhoto.id(), 1);
        attachments.attachToMessageAtPosition(question.id(), conversationId, firstPhoto.id(), 2);
        assertThat(firstPhoto.id()).isLessThan(lastPhoto.id());
        ChatAttachment deletedMiddle = attachments.findById(middlePhoto.id()).orElseThrow();
        deletedMiddle.markDeleted(Instant.now());
        attachments.save(deletedMiddle);

        chat.retryQuestion(dad, conversationId, event -> {
        });

        String input = stub().received().get(1).input();
        assertThat(input)
            .contains("- 1번째 사진: attachment_id=" + lastPhoto.id())
            .contains("- 3번째 사진: attachment_id=" + firstPhoto.id())
            .contains("- 2번째 사진: attachment_id=" + deletedMiddle.id(), "[보관 종료]");
        assertThat(input.indexOf("attachment_id=" + lastPhoto.id()))
            .isLessThan(input.indexOf("attachment_id=" + firstPhoto.id()));
    }


    private ChatAttachment createAttachment(Long conversationId, CurrentUser user, String name) {
        ChatAttachment attachment = attachments.save(ChatAttachment.of(
            conversationId, user.id(), name, "image/png", 1, Instant.now().plusSeconds(1)));
        attachment.nameStoredFile(attachment.id() + ".png");
        attachments.save(attachment);
        return attachment;
    }


    /** 이 테스트는 한 트랜잭션 안에서 돌아 기본 대화를 새 트랜잭션으로 만드는 길을 쓰지 못한다. 기본 대화 줄을 바로 둔다. */
    private Long room(CurrentUser user) {
        Long agentId = agents.findByCode("dad").orElseThrow().id();
        return conversations.save(Conversation.startedForRoom(user.id(), "대화방", agentId, Instant.now())).id();
    }


    private CurrentUser member() {
        AppUser user = users.save(AppUser.of("deleted-photo@example.com", "dad", 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            "dad",
            "dad",
            "dad",
            "http://agent-runtime.test/p/dad",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
