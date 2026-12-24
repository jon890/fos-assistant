package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실패한 플러그인 도구의 등록 이름으로 비밀 인자 선언을 찾는지 본다. */
class ConnectorSecretArgumentLookupTest {
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorSecretArgumentLookup lookup = new ConnectorSecretArgumentLookup(catalog);


    @Test
    @DisplayName("선언한 도구는 비밀 인자 이름을, 비밀 인자가 없는 도구는 빈 집합을 주고 선언에 없는 도구는 빈 값이다")
    void findsDeclarationByRegisteredName() {
        when(catalog.manifests()).thenReturn(List.of(new ConnectorManifest("demo-book", "검사용 장부", "", List.of(), "list_rows", "demo-book", 2,
            List.of(new ConnectorTool("list_rows", "READ", "none", null, null),
                new ConnectorTool("submit_rows", "WRITE", "none", null, null, List.of(), null, Map.of(), null, false, null, true, false, false,
                    false, List.of("approvalNumber"))))));

        assertThat(lookup.of("mcp__demo_book__submit_rows")).contains(Set.of("approvalNumber"));
        assertThat(lookup.of("mcp__demo_book__list_rows")).contains(Set.of());
        assertThat(lookup.of("mcp__demo_book__submit")).isEmpty();
        assertThat(lookup.of("mcp__other__submit_rows")).isEmpty();
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 예외 대신 빈 값을 주어 부르는 쪽이 인자를 통째로 가리게 한다")
    void isEmptyWhenCatalogFails() {
        when(catalog.manifests()).thenThrow(new IllegalStateException("catalog"));

        when(catalog.find("demo-book")).thenThrow(new IllegalStateException("catalog"));

        assertThat(lookup.of("mcp__demo_book__submit_rows")).isEmpty();
        assertThat(lookup.forWorkLog("demo-book", "mcp__demo_book__submit_rows")).isEmpty();
    }


    @Test
    @DisplayName("작업 기록은 선언에 없는 도구라도 플러그인이 비밀 인자를 하나도 선언하지 않았을 때만 통째로 가리지 않는다")
    void workLogHidesUndeclaredToolOnlyWhenPluginDeclaresSecrets() {
        ConnectorManifest plain = new ConnectorManifest("plain", "검사용 메모", "", List.of(), "list_rows", "plain", 2,
            List.of(new ConnectorTool("list_rows", "READ", "none", null, null)));
        ConnectorManifest secret = new ConnectorManifest("secret", "검사용 장부", "", List.of(), "list_rows", "secret", 2,
            List.of(new ConnectorTool("submit_rows", "WRITE", "none", null, null, List.of(), null, Map.of(), null, false, null, true, false, false,
                false, List.of("approvalNumber"))));
        when(catalog.manifests()).thenReturn(List.of(plain, secret));
        when(catalog.find("plain")).thenReturn(Optional.of(plain));
        when(catalog.find("secret")).thenReturn(Optional.of(secret));
        when(catalog.find("gone")).thenReturn(Optional.empty());

        assertThat(lookup.forWorkLog("secret", "mcp__secret__submit_rows")).contains(Set.of("approvalNumber"));
        assertThat(lookup.forWorkLog("secret", "mcp__secret__other")).isEmpty();
        assertThat(lookup.forWorkLog("plain", "mcp__plain__other")).contains(Set.of());
        assertThat(lookup.forWorkLog("gone", "mcp__gone__other")).isEmpty();
    }
}
