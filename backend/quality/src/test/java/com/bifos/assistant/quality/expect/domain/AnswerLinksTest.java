package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnswerLinksTest {

    @Test
    @DisplayName("답의 링크는 마크다운 대상과 맨 주소를 모두 찾고 전체 주소는 경로와 질의 문자열만 남긴다")
    void findsMarkdownAndBarePaths() {
        String answer = String.join("\n",
            "[예약 작업 만들기](/tasks/new) 에서 만들 수 있어요.",
            "연결은 /connections/google-calendar?agent=my-agent 화면에서 해요.",
            "[새 대화](https://assistant.example.com/new?agent=blog) 로 가세요.",
            "주소는 /memory.",
            "파일은 [여기](</files>) 가 아니라 /files 에 있어요.");

        List<String> links = AnswerLinks.of(answer);

        assertThat(links).contains("/tasks/new", "/connections/google-calendar?agent=my-agent", "/new?agent=blog", "/memory", "/files");
        assertThat(links).noneMatch(link -> link.startsWith("/assistant"));
    }


    @Test
    @DisplayName("줄바꿈 없는 공백과 전각 공백은 옛 판정처럼 주소를 끊는다")
    void unicodeSpacesEndBarePaths() {
        assertThat(AnswerLinks.of("주소는 /memory\u00A0입니다. 파일은 /files\u3000에 있어요")).containsExactly("/memory", "/files");
    }


    @Test
    @DisplayName("날짜나 분수 같은 슬래시는 링크로 읽지 않는다")
    void slashesInDatesAreNotLinks() {
        assertThat(AnswerLinks.of("11/20 에 3/4 만큼 했다. and/or")).isEmpty();
    }


    @Test
    @DisplayName("답이 링크한 예약 작업 번호만 찾고 목록 주소는 세지 않는다")
    void findsLinkedTaskIds() {
        String id = "0192f6a1-0000-7000-8000-000000000001";

        assertThat(AnswerLinks.taskIds("만들었어요. [아침 날씨](/tasks/" + id + ") 에서 바꿀 수 있어요. 목록은 /tasks 예요.")).containsExactly(id);
    }
}
