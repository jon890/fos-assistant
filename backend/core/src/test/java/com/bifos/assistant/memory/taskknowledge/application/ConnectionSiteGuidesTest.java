package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.loginguide.domain.SiteGuide;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 저장한 로그인 줄의 등록 도메인과 공용 작업 지식을 맞추고 요약과 약관 첫 줄을 꺼내는지 본다(docs/features/connectors/connection-guide/design.md 의
 * 「사이트와 작업 지식의 대응」). 작업 지식은 모두 합성 원문이다.
 */
class ConnectionSiteGuidesTest {

    private final ServicePlaybooks playbooks = mock(ServicePlaybooks.class);
    private final ConnectionSiteGuides guides = new ConnectionSiteGuides(playbooks, () -> false);


    @Test
    @DisplayName("한 등록 도메인의 하위 호스트를 맡은 작업 지식을 모두 사이트 key 차례로 고르고, 요약과 약관 첫 줄을 꺼내며, 공통 요령과 다른 도메인은 뺀다")
    void matchesByRegisteredDomain() {
        when(playbooks.all()).thenReturn(List.of(
            book("browser", "브라우저 공통", null, summary("공통 요령은 보이지 않아요")),
            book("portal-blog", "예시 블로그", "blog.example-portal.com", summary("글을 읽어요"), section("read", "읽는다")),
            book("portal-shop", "예시 쇼핑", "shop.example-portal.com", summary("- 상품을 찾아요\n- 값을 비교해요"),
                section(PlaybookFormat.TERMS, "\n  AI 접속을 막는 약관이 있어요  \n근거 줄")),
            book("other-shop", "다른 상점", "other-shop.com", summary("다른 일"))));

        Map<String, List<SiteGuide>> found = guides.forSites(Set.of("example-portal.com", "nothing.com"));

        assertThat(found.get("example-portal.com")).containsExactly(
            new SiteGuide("예시 블로그", "글을 읽어요", null),
            new SiteGuide("예시 쇼핑", "- 상품을 찾아요\n- 값을 비교해요", "AI 접속을 막는 약관이 있어요"));
        assertThat(found.get("nothing.com")).isEmpty();
    }


    @Test
    @DisplayName("요약 절이 없으면 요약은 null 이고, 약관 절만 있어도 작업 지식 이름과 약관 첫 줄은 준다")
    void missingSummary() {
        when(playbooks.all()).thenReturn(List.of(
            book("plain-shop", "예시 상점", "plain-shop.com", section("read", "읽는다"), section(PlaybookFormat.TERMS, "약관 안내"))));

        assertThat(guides.forSites(Set.of("plain-shop.com")).get("plain-shop.com"))
            .containsExactly(new SiteGuide("예시 상점", null, "약관 안내"));
    }


    @Test
    @DisplayName("요약이 1000자를 넘으면 넘는 첫 줄부터 자르고, 첫 줄부터 넘으면 요약이 없는 것으로 본다")
    void cutsLongSummary() {
        String line = "가".repeat(400);
        Playbook threeLines = book("long-shop", "긴 상점", "long-shop.com", summary(line + "\n" + line + "\n" + line));
        Playbook oneLine = book("wide-shop", "넓은 상점", "wide-shop.com", summary("나".repeat(1001)));

        assertThat(ConnectionSiteGuides.summary(threeLines)).isEqualTo(line + "\n" + line);
        assertThat(ConnectionSiteGuides.summary(oneLine)).isNull();
    }


    private static Playbook book(String site, String title, String domain, Playbook.Section... sections) {
        return new Playbook(site, title, domain == null ? List.of() : List.of(domain), null, List.of(sections));
    }


    private static Playbook.Section summary(String body) {
        return section(PlaybookFormat.SUMMARY, body);
    }


    private static Playbook.Section section(String key, String body) {
        return new Playbook.Section(key, key, PlaybookFormat.MAIN, body);
    }
}
