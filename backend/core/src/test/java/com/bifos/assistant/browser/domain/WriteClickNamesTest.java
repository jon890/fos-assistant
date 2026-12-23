package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 읽기만 하는 범위의 넓힌 누르기가 어느 요소를 받는지 본다(docs/features/proactive/briefing-personalization/design.md 의 「넓힌 누르기」). 화면 글은 지어낸
 * 값이다.
 */
class WriteClickNamesTest {

    @ParameterizedTest
    @ValueSource(strings = {"삭제", "일정 저장", "댓글 보내기", "참석", "초대 수락", "확인", "Save changes", "DELETE", "Sign out", "매수", "매도", "송금하기",
        "계좌 이체", "포인트 충전", "Sell", "Transfer", "Top up"})
    @DisplayName("쓰기 낱말을 담은 단추 이름은 대소문자와 앞뒤 글에 상관없이 쓰기로 본다")
    void writeWordsAreWrites(String label) {
        assertThat(WriteClickNames.write(label)).isTrue();
    }


    @ParameterizedTest
    @ValueSource(strings = {"다음 달", "주간", "더 보기", "11월 4일", "Next", ""})
    @DisplayName("달력을 넘기거나 보기를 바꾸는 이름과 빈 이름은 쓰기로 보지 않는다")
    void navigationNamesAreNotWrites(String label) {
        assertThat(WriteClickNames.write(label)).isFalse();
    }


    @Test
    @DisplayName("넓힌 누르기 종류가 있는 요소만 받고, 그 가운데 쓰기 이름인 것은 받지 않는다")
    void wideClickNeedsKindAndNonWriteName() {
        assertThat(PageRead.wideClick(Map.of("ref", "e1", "label", "다음 달", PageRead.CLICK_KIND, "undecided"), WriteClickNames::write)).isTrue();
        assertThat(PageRead.wideClick(Map.of("ref", "e2", "label", "주간", PageRead.CLICK_KIND, "tab_like"), WriteClickNames::write)).isTrue();
        assertThat(PageRead.wideClick(Map.of("ref", "e3", "label", "일정 삭제", PageRead.CLICK_KIND, "undecided"), WriteClickNames::write)).isFalse();
        assertThat(PageRead.wideClick(Map.of("ref", "e4", "label", "다음 달"), WriteClickNames::write)).as("제출 단추처럼 종류가 없는 요소").isFalse();
    }


    @Test
    @DisplayName("범위 안의 모델에는 받는 요소에 free_click 을 붙여 주고, 범위 밖의 모델에는 누르기 종류를 숨긴 지금 목록을 준다")
    void modelSeesWideClicksOnlyInScope() {
        PageRead read = new PageRead(PageReadStatus.OK, "calendar.example.com", "달력", "11월", false, List.of(
            Map.of("ref", "e1", "kind", "button", "label", "다음 달", PageRead.CLICK_KIND, "undecided"),
            Map.of("ref", "e2", "kind", "button", "label", "일정 삭제", PageRead.CLICK_KIND, "undecided"),
            Map.of("ref", "e3", "kind", "button", "label", "검색")), false, "doc");

        List<Map<String, Object>> wide = read.modelElements(false, WriteClickNames::write, Set.of());

        assertThat(wide.get(0)).containsEntry("free_click", true).doesNotContainKey(PageRead.CLICK_KIND);
        assertThat(wide.get(1)).doesNotContainKey("free_click").doesNotContainKey(PageRead.CLICK_KIND);
        assertThat(wide.get(2)).doesNotContainKey("free_click");
        assertThat(read.modelElements()).allSatisfy(each -> assertThat(each).doesNotContainKeys("free_click", PageRead.CLICK_KIND));
    }
}
