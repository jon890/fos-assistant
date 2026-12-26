package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.memory.application.MemoryTopicSimilarity;
import com.bifos.assistant.memory.application.dto.SimilarTopic;
import com.bifos.assistant.memory.application.QueryEmbedder;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@code memory_remember} 의 새 기억과 {@code knowledge_write} 의 새 문서 앞에서 비슷한 쓰는 중 주제 문서나 사용자 프로필 칸이 있으면 만들지 않고 돌려보낸다. 규칙은
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「비슷한 주제 막기(PR2)」 가 갖는다.
 *
 * <p>돌려보낸 문서는 그 origin 실행의 {@code MEMORY_SIMILAR} 문맥 출처 줄로 남는다. 같은 답에서 이미 보인 문서만 다시 걸리면 모델이 다른 주제라고 판단한
 * 것으로 보고 만들게 둔다(설계 DECISION14).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpSimilarTopics {

    /** 결과에 보이는 비슷한 문서 수의 상한이다. */
    static final int SHOWN_MAX = 3;

    private final MemoryTopicSimilarity similarity;
    private final QueryEmbedder queryEmbedder;
    private final ExecutionMemoryRefs memoryRefs;
    private final ExecutionContextSourceWriter contextSources;
    private final UserProfileService userProfiles;


    /**
     * 새 문서를 만들기 전에 부른다. 비슷한 문서가 새로 걸렸으면 돌려보낼 도구 결과를 내고, 아니면 비어 있다. 비밀값이 든 글은 저장 쪽이 거절하므로 보지 않는다.
     */
    public Optional<McpToolResult> refuse(
        McpCaller caller, MemoryAccess access, String documentKey, String title, String summary, String content) {
        if (MemorySecrets.present(title, content, summary)) {
            return Optional.empty();
        }
        Optional<McpToolResult> field = refuseProfileField(caller, title, summary, content);
        if (field.isPresent()) {
            return field;
        }
        String query = MemoryTopicSimilarity.queryOf(title, summary, content);
        // 질의 벡터는 트랜잭션 밖에서 만든다. 늦거나 실패하면 키워드 점수만 쓴다
        List<SimilarTopic> found = similarity.similarTo(caller.user(), access, documentKey, title, summary, content, queryEmbedder.embed(query));
        Long originId = caller.originExecution().id();
        Set<Long> shown = found.isEmpty() ? Set.of() : memoryRefs.similarShown(originId);
        List<SimilarTopic> fresh = found.stream().filter(topic -> !shown.contains(topic.id())).limit(SHOWN_MAX).toList();
        if (fresh.isEmpty()) {
            return Optional.empty();
        }
        fresh.forEach(topic -> contextSources.appendOnce(originId,
            new ContextSourceRef(ExecutionMemoryRefs.SIMILAR_SOURCE, "memory:" + topic.id(), "TITLE_ONLY", "UNKNOWN")));
        log.info("memory similar found userId={} executionId={} count={}", caller.user().id(), originId, fresh.size());
        return Optional.of(new McpToolResult(textOf(fresh), false).after(MemorySaveStatus.SIMILAR_FOUND.line()));
    }


    /**
     * 새 글이나 고친 글이 사용자 프로필 칸과 비슷하면 저장하지 않고 돌려보낼 결과를 낸다. 프로필이 꺼진 사용자는 보지 않는다. 같은 답에서 이미 돌려보낸 칸은
     * 다시 걸리지 않는다(docs/features/memory/user-profile/design.md 의 「기억 저장 기준의 변경(PR1)」).
     */
    public Optional<McpToolResult> refuseProfileField(McpCaller caller, String title, String summary, String content) {
        if (MemorySecrets.present(title, content, summary) || !userProfiles.active(caller.user().id())) {
            return Optional.empty();
        }
        List<String> fields = similarity.profileFieldsLike(title, summary, content);
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        Long originId = caller.originExecution().id();
        Set<String> shown = memoryRefs.similarProfileFieldsShown(originId);
        List<String> fresh = fields.stream().filter(key -> !shown.contains(key)).toList();
        if (fresh.isEmpty()) {
            return Optional.empty();
        }
        fresh.forEach(key -> contextSources.appendOnce(originId,
            new ContextSourceRef(ExecutionMemoryRefs.SIMILAR_SOURCE, ExecutionMemoryRefs.PROFILE_FIELD_REF_PREFIX + key, "TITLE_ONLY", "UNKNOWN")));
        log.info("memory profile field found userId={} executionId={} fields={}", caller.user().id(), originId, fresh);
        String labels = fresh.stream()
            .map(key -> UserProfileField.ofKey(key).map(UserProfileField::label).orElse(key))
            .collect(Collectors.joining(", "));
        return Optional.of(new McpToolResult("이 내용은 프로필 칸(" + labels + ")이다. 저장하지 않았다. "
            + "user_profile_update 로 쓴다. 칸이 아니면(가족의 생일, 보고 싶은 회사, 옛 회사 경력) 같은 호출을 다시 부른다.", false).after(MemorySaveStatus.PROFILE_FIELD.line()));
    }


    /** 결과 글이다. 주제는 사용자의 글이라 데이터로 감싼다. */
    static String textOf(List<SimilarTopic> topics) {
        String list = topics.stream()
            .map(topic -> "- 번호 " + topic.id() + " (" + kindOf(topic) + "): " + topic.title().replace('\n', ' '))
            .collect(Collectors.joining("\n"));
        return "비슷한 주제의 문서가 이미 있어 새로 만들지 않았다.\n"
            + ExternalData.wrap(list) + "\n"
            + "같은 주제면 줄마다 적힌 도구에 그 번호를 memory_id 로 주어 고친다. 기억 여럿을 하나로 합치려면 memory_remember 에 replaces 를 준다. "
            + "다른 주제면 같은 호출을 다시 부른다.";
    }


    /** 그 문서를 고치는 도구다. 문서는 knowledge_write, 기억은 memory_remember 만 고친다. 영역 key 를 함께 적는다. */
    private static String kindOf(SimilarTopic topic) {
        return topic.document()
            ? "문서 " + topic.collection() + ", knowledge_write 로 고친다"
            : "기억 " + topic.collection() + ", memory_remember 로 고친다";
    }
}
