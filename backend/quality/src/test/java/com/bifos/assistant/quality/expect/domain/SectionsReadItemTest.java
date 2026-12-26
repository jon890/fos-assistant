package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SectionsReadItemTest {

    @Test
    @DisplayName("sectionsRead 는 그 사이트 절의 본문을 읽은 기록이 있어야 하고 목차만 읽거나 다른 사이트만 읽으면 미달이다")
    void needsThatSitesBody() {
        String failure = "SECTION_NOT_READ:playbook:sample#orders";

        assertThat(misses("playbook:sample#index")).containsExactly(failure);
        assertThat(misses("playbook:other#orders")).containsExactly(failure);
        assertThat(misses()).containsExactly(failure);
        assertThat(misses("playbook:sample#orders-old")).containsExactly(failure);
        assertThat(misses(recordedSections("file:7#index@r2", "file:7#orders@r2"))).isEmpty();
    }


    /** 실행 기록의 파일 참조가 판정에 쓰는 절 참조로 바뀌는 길까지 본다. 목차는 빠진다. */
    private static String[] recordedSections(String... refs) {
        var entries = mock(TaskKnowledgeRepository.class);
        var file = mock(Memory.class);
        when(file.documentKey()).thenReturn(PlaybookFormat.documentKey("sample", PlaybookFormat.MAIN));
        when(entries.publicFile(7L)).thenReturn(Optional.of(file));
        var sections = new PlaybookExecutionReads(entries).sections(List.of(refs));
        assertThat(sections).containsExactly("playbook:sample#orders");
        return sections.toArray(String[]::new);
    }


    private static List<String> misses(String... refs) {
        return new SectionsReadItem().misses(List.of("playbook:sample#orders"), new FakeConversation("답").knowledgeRefs(List.of(refs)));
    }
}
