package com.bifos.assistant.orchestration.trace.application.port;

import java.util.Optional;
import java.util.Set;

/**
 * 플러그인 도구가 비밀이라고 선언한 인자 이름을 묻는다(ADR-20261225 / plugin-secret-arguments). {@code orchestration} 은 플러그인 선언을 모르므로
 * {@code connector} 가 구현한다.
 */
public interface PluginSecretArguments {

    /**
     * @param hermesTool 도구의 등록 이름
     * @return 그 도구가 선언한 비밀 인자 이름. 선언했지만 비밀 인자가 없으면 빈 집합이고, 그 도구의 선언을 찾지 못했거나 카탈로그를 읽지 못했으면 빈 값이다. 빈 값이면
     * 무엇이 비밀인지 모르므로 부르는 쪽은 인자를 통째로 가린다
     */
    Optional<Set<String>> of(String hermesTool);
}
