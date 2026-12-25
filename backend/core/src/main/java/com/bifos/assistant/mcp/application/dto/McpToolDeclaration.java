package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.mcp.domain.McpToolRule;
import java.util.Map;
import java.util.Set;

/**
 * 비서 도구 하나의 정보를 도구 곁에서 한 번 적는 선언이다. 모델이 받는 정의와 부를 수 있는 조건이 모두 여기서 나온다.
 *
 * @param lead 설명 첫 문장이 되는 영어 요지다. Hermes 의 도구 검색은 영어 낱말만 색인하고 매 실행 목록에는 설명의 첫 문장만 들어가서, 무엇을 하는지와 언제 부르는지를
 * 80자 이하의 영어 한 문장으로 적는다. 서비스 이름과 사이트 이름은 넣지 않는다. {@code McpToolCatalogTest} 가 모든 도구의 첫 문장을 검사한다
 * @param description 요지 뒤에 붙는 한국어 설명이다
 * @param rules 부를 수 있는 조건이다. 없으면 도구 자체의 권한만 따른다
 */
public record McpToolDeclaration(String name, String lead, String description, Map<String, Object> inputSchema, Set<McpToolRule> rules) {

    public McpToolDeclaration(String name, String lead, String description, Map<String, Object> inputSchema, McpToolRule... rules) {
        this(name, lead, description, inputSchema, Set.of(rules));
    }


    /** {@code tools/list} 에 싣는 모양이다. */
    public Map<String, Object> definition() {
        return Map.of("name", name, "description", lead + " " + description, "inputSchema", inputSchema);
    }
}
