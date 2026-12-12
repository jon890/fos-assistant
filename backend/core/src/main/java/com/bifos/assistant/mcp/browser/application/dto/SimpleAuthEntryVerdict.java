package com.bifos.assistant.mcp.browser.application.dto;

import java.util.List;
import java.util.Map;

/**
 * 간편인증 도구가 여는 항목을 누르기 전의 확인 결과다(chat-service-connection 설계 「PR8 간편인증 카드」 의 「여는 항목 누르기」, 설계 DECISION14).
 *
 * @param refusal 누르지 않을 때의 도구 결과. 눌러도 되면 null 이다
 * @param identity 확인한 문서와 요소의 신원. 누르는 쪽이 탭을 쥔 채 다시 읽어 같을 때만 누른다. 거절이면 빈 목록이다
 */
public record SimpleAuthEntryVerdict(Map<String, Object> refusal, List<Object> identity) {

    public SimpleAuthEntryVerdict {
        identity = List.copyOf(identity);
    }


    public static SimpleAuthEntryVerdict refused(Map<String, Object> refusal) {
        return new SimpleAuthEntryVerdict(refusal, List.of());
    }


    public boolean allowed() {
        return refusal == null;
    }
}
