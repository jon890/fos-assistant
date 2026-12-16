package com.bifos.assistant.browser.loginguide.application.port;

import com.bifos.assistant.browser.loginguide.domain.SiteGuide;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 저장한 로그인 줄의 사이트마다 공용 작업 지식이 가진 요약과 약관 안내를 읽는다(docs/features/connectors/connection-guide/design.md 의 「포트」).
 * 작업 지식은 {@code browser} 보다 위 패키지인 {@code memory} 가 가지므로 {@code memory.taskknowledge.application} 이 구현한다.
 */
public interface SiteGuides {

    /**
     * 등록 도메인마다 그 도메인의 공용 작업 지식 안내다. 사이트 key 차례이고, 없는 도메인은 빈 목록이다. 읽지 못하면 예외를 던진다.
     *
     * @param sites 저장한 로그인 줄의 등록 도메인
     */
    Map<String, List<SiteGuide>> forSites(Set<String> sites);
}
