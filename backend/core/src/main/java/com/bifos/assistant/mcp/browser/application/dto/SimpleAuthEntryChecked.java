package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.OwnedSite;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 간편인증 여는 항목 확인의 결과다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」). 거절이면 도구 결과만 있고,
 * 받았으면 서버가 대신 누를 때 브라우저 서비스에 그대로 넘길 화면과 요소가 있다.
 *
 * @param refused 받지 않았을 때의 도구 결과. 받았으면 null 이다
 * @param seen 확인할 때 읽은 화면. 창 번호와 문서의 주소, 문서가 열린 시각이 들어 있다
 * @param ref 읽기 도구의 요소 번호
 * @param target 확인한 요소의 대상 줄
 * @param site 지금 화면의 사이트(등록 도메인)
 * @param ownedSites 플러그인이 맡는 사이트
 * @param inside 그 주소가 여는 항목의 경계 안인가. 누르기 직전과 누른 뒤의 주소를 다시 볼 때 쓴다
 */
public record SimpleAuthEntryChecked(Map<String, Object> refused, ScreenRead seen, String ref, BrowserScreenLink.ActTarget target, String site,
    List<OwnedSite> ownedSites, Predicate<String> inside) {

    public static SimpleAuthEntryChecked refused(Map<String, Object> result) {
        return new SimpleAuthEntryChecked(result, null, null, null, null, List.of(), url -> false);
    }


    /** 받지 않았으면 그 도구 결과다. */
    public Optional<Map<String, Object>> refusal() {
        return Optional.ofNullable(refused);
    }
}
