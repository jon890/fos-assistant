package com.bifos.assistant.mcp;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeWriteArguments;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeTools;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.McpSimilarTopics;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryRelevance;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemoryTopicSimilarity;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.config.MemoryRelevanceProperties;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 사용자 프로필 칸을 기억으로 남기려 하면 돌려보내는 검사다(docs/features/memory/user-profile/design.md 의 「기억 저장 기준의 변경(PR1)」). */
class McpProfileFieldSimilarityTest {

    private static final CurrentUser USER = new CurrentUser(7L, "profile-field@example.test", "사용자", 1L, UserRole.MEMBER);

    private final MemoryTopicSimilarity similarity = new MemoryTopicSimilarity(null, MemoryRelevance.keywordOnly(ApplicationSettings.of(MemoryRelevanceProperties.class)), null);
    private final ExecutionMemoryRefs refs = mock(ExecutionMemoryRefs.class);
    private final ExecutionContextSourceWriter sources = mock(ExecutionContextSourceWriter.class);
    private final UserProfileService profiles = mock(UserProfileService.class);
    private final McpSimilarTopics topics = new McpSimilarTopics(similarity, mock(QueryEmbedder.class), refs, sources, profiles);
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.agentId()).thenReturn(3L);
        caller = new McpCaller(USER, origin, mock(McpCallContext.class));
        when(profiles.active(USER.id())).thenReturn(true);
        when(refs.similarProfileFieldsShown(31L)).thenReturn(Set.of());
    }


    @Test
    @DisplayName("호칭 글은 부를 이름 칸과, 아이 생일은 생일 칸과 비슷하다고 보고, 매운 음식은 어느 칸과도 비슷하지 않다")
    void scoresFields() {
        assertThat(similarity.profileFieldsLike("호칭", "앞으로 지수라고 불러 달라고 했다", "사용자가 앞으로 지수라고 불러 달라고 했다")).contains("name");
        assertThat(similarity.profileFieldsLike("말투", "반말로 해 달라고 했다", "앞으로 반말로 해 달라고 했다")).contains("tone");
        assertThat(similarity.profileFieldsLike("아이 생일", "아이 생일은 7월 3일", "아이 생일은 7월 3일이다")).contains("dates");
        assertThat(similarity.profileFieldsLike("음식 취향", "매운 음식을 못 먹는다", "매운 음식을 못 먹는다")).isEmpty();
    }


    @Test
    @DisplayName("프로필 칸과 비슷한 새 기억은 status=profile_field 로 돌려보내고 그 칸을 profile_field:<키> 줄로 남긴다")
    void refusesAndRecords() {
        Optional<McpToolResult> refused = topics.refuseProfileField(caller, "호칭", "앞으로 지수라고 불러 달라고 했다", "앞으로 지수라고 불러 달라고 했다");

        assertThat(refused).isPresent();
        assertThat(refused.get().text()).contains("status=profile_field").contains("부를 이름").contains("user_profile_update");
        verify(sources).appendOnce(any(), any());
    }


    @Test
    @DisplayName("같은 답에서 이미 돌려보낸 칸이면 두 번째 호출은 칸이 아니라고 본 것으로 보고 받는다")
    void secondCallPasses() {
        when(refs.similarProfileFieldsShown(31L)).thenReturn(Set.of("name"));

        assertThat(topics.refuseProfileField(caller, "호칭", "앞으로 지수라고 불러 달라고 했다", "앞으로 지수라고 불러 달라고 했다")).isEmpty();
    }


    @Test
    @DisplayName("프로필이 꺼진 사용자는 옛 동작이라 프로필 칸과 점수를 매기지 않는다")
    void inactiveUserSkips() {
        when(profiles.active(USER.id())).thenReturn(false);

        assertThat(topics.refuseProfileField(caller, "호칭", "앞으로 지수라고 불러 달라고 했다", "앞으로 지수라고 불러 달라고 했다")).isEmpty();
        verify(sources, never()).appendOnce(any(), any());
    }


    @Test
    @DisplayName("memory_remember 의 memory_id 고침도 프로필 칸 글이면 고치지 않고 돌려보낸다")
    void updatePathRefuses() {
        MemoryService memories = mock(MemoryService.class);
        when(memories.accessOf(anyLong())).thenReturn(MemoryAccess.of(Set.of("core")));
        MemoryCaptureService captures = mock(MemoryCaptureService.class);
        McpMemoryRemember remember = new McpMemoryRemember(memories, captures, mock(McpCaptureJudge.class), topics);

        Map<String, Object> result = remember.remember(caller, "호칭", "앞으로 지수라고 불러 달라고 했다", "앞으로 지수라고 불러 달라고 했다", 12L, null, List.of(), null);

        assertThat(textOf(result)).contains("status=profile_field");
        verify(captures, never()).remember(any(), any(), any());
    }


    @Test
    @DisplayName("knowledge_write 로 이미 있는 지식 문서를 고칠 때도 프로필 칸 글이면 고치지 않고 돌려보낸다")
    void knowledgeUpdateRefuses() {
        MemoryService memories = mock(MemoryService.class);
        when(memories.accessOf(anyLong())).thenReturn(MemoryAccess.of(Set.of("core")));
        KnowledgeDocuments knowledge = mock(KnowledgeDocuments.class);
        McpKnowledgeTools tools = new McpKnowledgeTools(knowledge, memories, topics, mock(McpCaptureJudge.class));

        McpToolResult result = tools.write(caller, new KnowledgeWriteArguments(null, "커리어: 현재 경력", "지금 다니는 회사는 오름회사이고 직업은 백엔드 개발자다", "지금 회사 오름회사, 직업 백엔드 개발자", 40L, null, null, null, null));

        assertThat(result.text()).contains("status=profile_field").contains("직업과 회사");
        verify(knowledge, never()).write(any(), any());
    }


    @SuppressWarnings("unchecked")
    private static String textOf(Map<String, Object> result) {
        return String.valueOf(((List<Map<String, Object>>)result.get("content")).getFirst().get("text"));
    }
}
