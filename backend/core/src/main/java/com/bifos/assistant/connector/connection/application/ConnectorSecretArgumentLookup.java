package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.orchestration.trace.application.port.PluginSecretArguments;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 플러그인 도구의 비밀 인자 선언을 카탈로그 캐시에서 찾는다(ADR-20261225 / plugin-secret-arguments).
 *
 * <p>등록 이름은 원래 이름으로 되돌릴 수 없어 선언한 도구마다 등록 이름을 계산해 견준다. 같은 등록 이름이 둘 이상이면 선언을 모두 합친다. 바인딩은 보지 않는다.
 * 부른 뒤 떼어 낸 플러그인의 실패도 같은 선언으로 가려야 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorSecretArgumentLookup implements PluginSecretArguments {
    private final ConnectorCatalogCache catalog;


    @Override
    public Optional<Set<String>> of(String hermesTool) {
        try {
            List<ToolPolicy> declared = catalog.manifests().stream()
                .filter(manifest -> manifest.mcpServer() != null)
                .flatMap(manifest -> manifest.tools().stream()
                    .filter(tool -> HermesToolName.of(manifest.mcpServer(), tool.name()).equals(hermesTool)))
                .map(ConnectorToolPolicies::policy)
                .flatMap(Optional::stream)
                .toList();
            return declared.isEmpty() ? Optional.empty()
                : Optional.of(declared.stream().flatMap(policy -> policy.secretArguments().stream()).collect(Collectors.toUnmodifiableSet()));
        } catch (RuntimeException ex) {
            log.warn("플러그인 선언을 읽지 못해 실패한 인자를 통째로 가린다 reason={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /**
     * 작업 기록에서 가릴 인자 이름이다. 도구의 선언은 {@link #of} 와 같은 조회로 찾아 실행 기록과 답이 갈리지 않는다.
     *
     * <p>도구의 선언을 찾지 못했으면 그 플러그인을 본다. 비밀 인자를 하나도 선언하지 않은 플러그인이면 빈 집합이다. 하나라도 선언했거나, 카탈로그를 읽지
     * 못했거나, 카탈로그에 그 플러그인이 없으면 빈 값이고 부르는 쪽은 인자를 통째로 가린다.
     */
    public Optional<Set<String>> forWorkLog(String connectorId, String hermesTool) {
        Optional<Set<String>> declared = of(hermesTool);
        if (declared.isPresent()) {
            return declared;
        }
        try {
            return catalog.find(connectorId)
                .filter(manifest -> manifest.tools().stream()
                    .allMatch(tool -> tool.secretArguments() != null && tool.secretArguments().isEmpty()))
                .map(manifest -> Set.of());
        } catch (RuntimeException ex) {
            // 읽기 실패는 위 조회가 이미 남겼다.
            return Optional.empty();
        }
    }
}
