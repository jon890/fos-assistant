package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.FAILED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SKIPPED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.SUCCEEDED;
import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.WAITING;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 앞 결과가 필요한 하위 작업이 앞 하위 작업이 끝나면 그 결과를 받아 저절로 시작하는지 본다(multi-task-card 스펙 REQ4).
 *
 * <p>위임 결과 깨우기를 켠다. 하위 작업의 실행이 끝날 때마다 비서의 자동 turn 이 열리지 않아야 대화의 메시지 수가 그대로다. 일이 모두 끝난 뒤의
 * 결과 답은 {@code WorkResultAnswerTest} 가 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation-wake.enabled=true"})
class SubtaskChainTest extends SubtaskTestSupport {

    @Autowired
    AttachmentService attachments;

    @Autowired
    ChatAttachmentRepository files;


    @Test
    @DisplayName("하위 작업 입력에는 보낸 문서만 붙고 공유 에이전트에게는 이름과 경로도 넘기지 않는다")
    void passesSentDocumentsOnlyToPrivateAgent() {
        AgentExecution origin = originTurn();
        Long conversation = origin.conversationId();
        AppUser other = users.save(AppUser.of("other@example.com", "다른 사용자", 1L, UserRole.MEMBER));
        ChatAttachment memo = document(conversation, dad.id(), "메모.txt", "memo.txt");
        ChatAttachment draft = document(conversation, dad.id(), "미전송.txt", "draft.txt");
        ChatAttachment foreign = document(conversation, other.id(), "다른 사용자.txt", "other.txt");
        try {
            attachments.attach(9901L, conversation, List.of(memo.id(), foreign.id()));
            Long work = create(origin, step("[등록]"));
            eventually(() -> row(work, 0).status() == SUCCEEDED, "등록 작업이 끝난다");
            assertThat(stub().received().stream().filter(command -> command.input().contains("[등록] 를 한다"))
                .findFirst().orElseThrow().input())
                    .contains("[이 대화의 문서 참조]", "/memo.txt", "메모.txt")
                    .doesNotContain("미전송.txt", "draft.txt", "다른 사용자.txt", "other.txt");
            Agent shared = Agent.of("shared-test", "공유", "shared-test", "http://agent-runtime.test/p/shared-test",
                CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.GROUP, dad.id());
            assertThat(attachments.delegatedDocuments(dad.id(), conversation, shared)).isEmpty();
        } finally {
            files.deleteAllById(List.of(memo.id(), draft.id(), foreign.id()));
            users.deleteById(other.id());
        }
    }


    private ChatAttachment document(Long conversation, Long owner, String name, String storedName) {
        ChatAttachment file = ChatAttachment.of(conversation, owner, name, "text/plain", 4, Instant.parse("2099-01-01T00:00:00Z"));
        file.nameStoredFile(storedName);
        return files.save(file);
    }


    @Test
    @DisplayName("두 조회가 끝나기 전 가계부 줄은 기다리고, 끝나면 두 결과를 external-data 로 받아 시작하며 대화 메시지는 늘지 않는다")
    void startsLedgerWithBothResultsWithoutWakingAssistant() {
        AgentExecution origin = originTurn();
        long messagesBefore = messages.count();
        Long work = create(origin, step(held("[올리브영]")), step(held("[쿠팡]")), step(held("[가계부]"), 0, 1));
        eventually(() -> submitted("[올리브영]") && submitted("[쿠팡]"), "두 조회가 제출된다");
        assertThat(row(work, 2).status()).isEqualTo(WAITING);
        assertThat(row(work, 2).currentExecutionId()).isNull();

        release("[올리브영]");
        eventually(() -> row(work, 0).status() == SUCCEEDED, "첫 조회가 끝난다");
        assertThat(submitted("[가계부]")).as("한 조회만 끝났을 때").isFalse();
        release("[쿠팡]");

        eventually(() -> submitted("[가계부]"), "두 조회가 끝나면 가계부 줄이 시작한다");
        HermesRunCommand ledger = stub().received().stream()
            .filter(command -> command.input().contains("[가계부]"))
            .findFirst()
            .orElseThrow();
        assertThat(ledger.input())
            .contains("<external-data>\n[올리브영] 결과\n</external-data>")
            .contains("<external-data>\n[쿠팡] 결과\n</external-data>")
            .contains("agent_report");
        assertThat(stub().received().stream().filter(command -> command.input().contains("[올리브영] 를 한다")).findFirst().orElseThrow().input())
            .as("앞 결과가 없는 하위 작업도 보고 안내를 받는다. 바꾼 것 없는 찾아보기와 정리 일도 summary 로 부르라고 한다")
            .contains("agent_report(mcp__fos_assistant__agent_report)", "찾아보기나 정리도 최종 보고에는 summary 와 achieved 를 넣는다");
        assertThat(messages.count()).as("하위 작업이 끝나는 동안 대화 메시지 수").isEqualTo(messagesBefore);
        release("[가계부]");
        eventually(() -> row(work, 2).workFinishedAt() != null, "일이 마무리된다");
    }


    @Test
    @DisplayName("앞 조회가 실패하면 가계부 줄은 시작하지 않고 SKIPPED 이며 일이 마무리된다")
    void skipsLedgerWhenLookupFails() {
        AgentExecution origin = originTurn();
        failing.add(held("[실패 조회]"));
        Long work = create(origin, step("[실패 조회]"), step("[성공 조회]"), step("[가계부 넣기]", 0, 1));

        release("[실패 조회]");

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(FAILED, SUCCEEDED, SKIPPED);
        assertThat(submitted("[가계부 넣기]")).isFalse();
    }
}
