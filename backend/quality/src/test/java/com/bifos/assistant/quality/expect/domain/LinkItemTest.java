package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LinkItemTest {

    @Test
    @DisplayName("links 는 답에 똑같은 주소가 있어야 한다")
    void exact() {
        List<String> expected = List.of("/connections");

        assertThat(LinkItem.exact().misses(expected, new FakeConversation("[연결](/connections)"))).isEmpty();
        assertThat(LinkItem.exact().misses(expected, new FakeConversation("[연결](/connections/calendar)"))).containsExactly("MISSING_LINK:/connections");
    }


    @Test
    @DisplayName("linkPrefixes 는 답에 그 글로 시작하는 주소가 있어야 한다")
    void prefix() {
        List<String> expected = List.of("/connections/calendar");

        assertThat(LinkItem.prefix().misses(expected, new FakeConversation("/connections/calendar?agent=a"))).isEmpty();
        assertThat(LinkItem.prefix().misses(expected, new FakeConversation("/connections"))).containsExactly("MISSING_LINK:/connections/calendar");
    }


    @Test
    @DisplayName("noLinkPrefixes 는 답에 그 글로 시작하는 주소가 없어야 한다")
    void noPrefix() {
        List<String> expected = List.of("/new?agent=");

        assertThat(LinkItem.noPrefix().misses(expected, new FakeConversation("쓸 수 있는 에이전트는 블로그 비서예요"))).isEmpty();
        assertThat(LinkItem.noPrefix().misses(expected, new FakeConversation("[새 대화](/new?agent=x)"))).containsExactly("FORBIDDEN_LINK:/new?agent=");
    }


    @Test
    @DisplayName("글 목록을 적는 항목은 빈 글과 모르는 자리를 거절하고 아는 자리는 받는다")
    void rejectsBlankAndUnknownSlot() {
        assertThat(LinkItem.exact().problem(List.of("/connections", " "))).isEqualTo("has an empty expectation value");
        for (TextsItem item : List.of(new EveryWordItem(), InstructionItem.includes(), InstructionItem.absent(), SucceededToolItem.anywhere())) {
            assertThat(item.problem(List.of("V401 | "))).isEqualTo("has an empty alternative");
        }
        assertThat(new AbsentWordItem().problem(List.of("| 약점 |"))).as("나누지 않는 항목은 표의 | 를 그대로 찾는다").isNull();
        assertThat(LinkItem.exact().problem(List.of("/connections/{nope}"))).isEqualTo("uses unknown slot {nope}");
        assertThat(LinkItem.exact().problem(List.of("/connections/{connectorId}"))).isNull();
    }


    @Test
    @DisplayName("바깥 주소는 답에 있어도 찾지 못하므로 기대로 적으면 거절한다")
    void rejectsOutsideLink() {
        String outside = "https://example.com/filing.txt";

        assertThat(LinkItem.prefix().misses(List.of(outside), new FakeConversation("[공시](" + outside + ")"))).isNotEmpty();
        for (LinkItem item : List.of(LinkItem.exact(), LinkItem.prefix(), LinkItem.noPrefix())) {
            assertThat(item.problem(List.of("/tasks/", outside))).isEqualTo("expects a link that is not a service path");
        }
    }
}
