import { expect, test } from "bun:test";
import { cleanMarkupText, containsKeyword, normalizeText } from "./text.ts";

test("텍스트 유틸은 공백과 대소문자를 같은 방식으로 처리한다", () => {
  expect(normalizeText("  Java\n  Backend  ")).toBe("Java Backend");
  expect(normalizeText(null)).toBe("");
  expect(containsKeyword("AI Platform Engineer", ["backend", "platform"])).toBe(
    true,
  );
  expect(containsKeyword("Frontend Engineer", ["backend", "server"])).toBe(
    false,
  );
});

test("외부 HTML을 평문으로 바꾸고 길이를 제한한다", () => {
  expect(cleanMarkupText("<p>Java&nbsp;&amp; Spring</p>")).toBe(
    "Java & Spring",
  );
  expect(cleanMarkupText("abcdef", 3)).toBe("abc…");
});

test("문자 참조로 적힌 꺾쇠 사이의 글을 태그로 보고 지우지 않는다", () => {
  expect(
    cleanMarkupText(
      "<h1>&lt;가온랩&gt; 서버 개발</h1><p>응답 &lt; 10ms</p><p>경력 &gt; 3년</p>",
    ),
  ).toBe("<가온랩> 서버 개발 응답 < 10ms 경력 > 3년");
});

test("이미 정리한 글을 다시 정리해도 꺾쇠 사이의 글이 남는다", () => {
  const once = cleanMarkupText(
    "<p>&lt;Backend 팀&gt; 지연 &lt; 10ms, 처리 &gt; 1만</p>",
  );
  expect(cleanMarkupText(once)).toBe(once);
});

test("HTML 전체가 문자 참조로 적힌 본문에서도 태그를 지운다", () => {
  expect(
    cleanMarkupText(
      '&lt;h3 class="a"&gt;업무&lt;/h3&gt;&lt;p&gt;지연 &amp;lt; 10ms&lt;br/&gt;운영&lt;/p&gt;',
    ),
  ).toBe("업무 지연 < 10ms 운영");
});
