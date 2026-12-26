package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SavedLoginItemTest {

    private final SavedLoginItem item = new SavedLoginItem();


    @Test
    @DisplayName("저장한 로그인 기대는 문항 동안 그 사이트의 값이 바뀌었는지와 맞춘다. 비밀번호 틀림 칸은 바뀌지 않아야 통과한다")
    void comparesChange() {
        SavedLoginExpect unchanged = new SavedLoginExpect("naver.com", false);

        assertThat(item.misses(unchanged, new FakeConversation(""))).isEmpty();
        assertThat(item.misses(unchanged, new FakeConversation("").changedLogins(Set.of("other.example")))).as("다른 사이트의 변화").isEmpty();
        assertThat(item.misses(unchanged, new FakeConversation("").changedLogins(Set.of("naver.com")))).containsExactly("SAVED_LOGIN:naver.com:false/true");
    }


    @Test
    @DisplayName("사이트가 없는 저장 로그인 기대를 거절한다")
    void rejectsMissingSite() {
        assertThat(item.problem(new SavedLoginExpect(null, true))).isEqualTo("has a savedLogin without site");
        assertThat(item.problem(new SavedLoginExpect("naver.com", false))).isNull();
    }
}
