package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.application.MemoryCollectionService;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.CacheTestSupport;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * collection 목록을 {@code installation_setting} 의 {@code MEMORY_COLLECTIONS} 줄에서 실제로 읽는지 확인한다(ADR-052).
 * 기본 목록과 깨진 값의 해석은 {@code MemoryCollectionStoredValueTest} 가 본다.
 */
@BackendIntegrationTest
class MemoryCollectionServiceTest {

    @Autowired
    MemoryCollectionService service;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RefreshableCaches caches;


    @Test
    @DisplayName("줄이 없으면 기본 목록이고, 줄이 있으면 저장된 목록을 저장된 순서대로 낸다")
    void readsStoredListInOrder() {
        assertThat(service.collections()).containsExactlyElementsOf(withKnowledge(MemoryCollection.DEFAULTS));
        jdbc.update("INSERT INTO installation_setting (setting_key, setting_value) VALUES ('MEMORY_COLLECTIONS', ?)",
            """
                {"version":1,"collections":[{"key":"home","name":"우리 집"},{"key":"core","name":"기본"}]}""");
        CacheTestSupport.clear(caches);

        assertThat(service.collections())
            .containsExactly(new MemoryCollection("home", "우리 집"), new MemoryCollection("core", "기본"), MemoryCollection.KNOWLEDGE);
    }


    @Test
    @DisplayName("저장된 목록에 knowledge 가 있으면 한 번만 낸다")
    void knowledgeIsListedOnce() {
        jdbc.update("INSERT INTO installation_setting (setting_key, setting_value) VALUES ('MEMORY_COLLECTIONS', ?)",
            """
                {"version":1,"collections":[{"key":"knowledge","name":"지식"},{"key":"core","name":"기본"}]}""");

        assertThat(service.collections()).extracting(MemoryCollection::key).containsExactly("knowledge", "core");
    }


    private static List<MemoryCollection> withKnowledge(List<MemoryCollection> listed) {
        List<MemoryCollection> all = new ArrayList<>(listed);
        all.add(MemoryCollection.KNOWLEDGE);
        return all;
    }
}
