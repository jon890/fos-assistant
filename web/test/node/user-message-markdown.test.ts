import assert from "node:assert/strict";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import { loadMounted } from "./mounted-screen.ts";

/**
 * 내 말풍선의 글이 마크다운으로 그려지면서도 사람이 그냥 쓴 글의 뜻이 바뀌지 않는지 본다(docs/features/chat/chat/flow.md 의
 * 「내가 보낸 글의 모양」). 색 대비와 넘침은 user-message-markdown.spec.ts 가 본다.
 */

const { UserMessageText } = loadMounted<{
  UserMessageText: ComponentType<{ text: string }>;
}>("src/components/chat/user-message-text.tsx");

const { OutgoingMessageView } = loadMounted<{
  OutgoingMessageView: ComponentType<{ message: unknown }>;
}>("src/components/chat/outgoing-message.tsx");

/** 클래스와 새 창 속성을 뺀 HTML 이다. 바깥 감싸개는 뺀다. */
function draw(text: string): string {
  return renderToStaticMarkup(createElement(UserMessageText, { text }))
    .replaceAll(/ (?:class|target|rel|node)="[^"]*"/g, "")
    .replace(/^<div>([\s\S]*)<\/div>$/, "$1");
}

/** 글자만 남긴다. */
function read(text: string): string {
  return draw(text)
    .replaceAll(/<[^>]+>/g, "")
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&quot;", '"')
    .replaceAll("&#x27;", "'")
    .replaceAll("&amp;", "&");
}

test("굵은 글씨, 제목, 목록, 링크, 코드, 표, 인용, 구분선을 그린다", () => {
  const html = draw(
    [
      "# 이번 주 정리",
      "**볼 메일**은 [안내](https://example.com/a) 와 `status` 다",
      "",
      "- 하나",
      "  - 하위",
      "- [x] 끝난 일",
      "",
      "> 인용",
      "",
      "---",
      "",
      "| 가 | 나 |",
      "| --- | --- |",
      "| 1 | 2 |",
    ].join("\n"),
  );
  for (const part of [
    "<h1>이번 주 정리</h1>",
    "<strong>볼 메일</strong>은",
    '<a href="https://example.com/a">안내</a>',
    "<code>status</code>",
    "<ul><li>하나<ul><li>하위</li></ul></li><li>☑ 끝난 일</li></ul>",
    "<blockquote><p>인용</p></blockquote>",
    "<hr/>",
    "<th>가</th>",
    "<td>2</td>",
  ])
    assert.ok(html.includes(part), `${part} 가 없다: ${html}`);
});

test("줄바꿈 하나는 줄이 바뀌고 빈 줄은 문단을 나누며, 줄 끝 빈칸이 줄을 더 만들지 않는다", () => {
  assert.equal(
    draw("첫 줄\n둘째 줄  \n셋째 줄\r\n넷째 줄\n\n다음 문단"),
    "<p>첫 줄\n둘째 줄\n셋째 줄\n넷째 줄</p><p>다음 문단</p>",
  );
  assert.equal(
    draw("**가**\n**나**\n- 첫 줄\n  이어진 줄\n  - 하위\n\n- 다음"),
    "<p><strong>가</strong>\n<strong>나</strong></p><ul><li><p>첫 줄\n이어진 줄</p><ul><li>하위</li></ul></li><li><p>다음</p></li></ul>",
  );
});

test("들여쓴 줄은 코드가 되지 않고 빈칸이 그대로 남는다", () => {
  assert.equal(draw("    네 칸 들여쓴 글"), "<p>    네 칸 들여쓴 글</p>");
  assert.equal(
    draw("오류가 났어\n    at open (app.ts:10)\n\tat run"),
    "<p>오류가 났어\n    at open (app.ts:10)\n    at run</p>",
  );
});

test("울타리를 친 코드만 코드이고, 울타리에 붙여 쓴 글과 닫지 않은 물결은 사라지지 않는다", () => {
  assert.match(draw("```ts\nconst a = 1;\n```"), /<pre><code>const a = 1;/);
  assert.match(
    draw("```이 코드 고쳐 줘\na = 1\n```"),
    /<pre><code>이 코드 고쳐 줘\na = 1<\/code>/,
  );
  assert.equal(
    draw("~~~ 신난다\n내일 **봐**"),
    "<p>~~~ 신난다\n내일 <strong>봐</strong></p>",
  );
  assert.equal(draw("끝\n```"), "<p>끝\n```</p>");
  assert.match(draw("```mermaid\nflowchart LR\n```"), /<pre><code>flowchart/);
});

test("HTML 은 글자로 보이고 그림은 불러오지 않고 링크로 보인다", () => {
  const html = "<b>굵게</b> <img src=x onerror=alert(1)>\n<div>\n상자\n</div>";
  assert.equal(read(html), html);
  assert.doesNotMatch(draw(html), /<(?:b|img|div)\b/);
  assert.equal(read("a &amp; b"), "a &amp; b");
  assert.equal(
    draw("![지도](https://example.com/map.png)"),
    '<p><a href="https://example.com/map.png">지도</a></p>',
  );
  assert.equal(draw("![지도](map.png)"), "<p>![지도](map.png)</p>");
});

test("주소가 아닌 링크 모양과 주소 정의, 각주는 쓴 글자로 보인다", () => {
  for (const text of [
    "목록[0](값) 이 비어",
    "[열기](javascript:alert(1))",
    "[메모]: 내일 할 일",
    "[^1]: 각주 모양",
    "C:\\작업\\.config 와 \\*",
    "#",
    "#태그",
  ])
    assert.equal(draw(text), `<p>${text}</p>`);
});

test("번호는 쓴 번호와 괄호로 보이고 날짜는 목록이 되지 않는다", () => {
  assert.equal(
    draw("1) 우유\n1) 빵\n\n3. 셋째"),
    "<ol><li><span>1) </span><div>우유</div></li><li><span>1) </span><div>빵</div></li></ol>" +
      '<ol start="3"><li><span>3. </span><div>셋째</div></li></ol>',
  );
  assert.equal(
    draw("+ 배송비 3,000원"),
    "<ul><li><span>+ </span><div>배송비 3,000원</div></li></ul>",
  );
  for (const text of ["2026. 12. 28 모임", "12. 25. 저녁", "2026. 새해"])
    assert.equal(draw(text), `<p>${text}</p>`);
});

test("목록, 인용, 표 바로 아래에 이어 쓴 줄은 그 안으로 들어가지 않는다", () => {
  assert.match(
    draw("1) 우유\n2) 빵\n이거 사다 줘"),
    /빵<\/div><\/li><\/ol><p>이거 사다 줘<\/p>$/,
  );
  assert.equal(
    draw("> 받은 말\n내 생각"),
    "<blockquote><p>받은 말</p></blockquote><p>내 생각</p>",
  );
  assert.match(
    draw("| 가 | 나 |\n|---|---|\n| 1 | 2 |\n표 봐 줘"),
    /<\/table><\/div><\/div><p>표 봐 줘<\/p>$/,
  );
  assert.equal(draw("제목\n---\n본문"), "<p>제목</p><hr/><p>본문</p>");
});

test("물결, 별표, 밑줄, 금액, 이모지가 든 보통 글은 쓴 글자 그대로다", () => {
  for (const text of [
    "1~2시, 40만~70만 원",
    "네~~그래요~~ 좋아요~~",
    "3*4*5 = 60, 2**3**4",
    "주의*: 값 참고*: 끝",
    "카드 1234-****-****-5678",
    "__init__.py 와 _이름_",
    "총 ₩12,000 (-10%) $5 🎉👨‍👩‍👧",
    "두  칸   띄움",
  ])
    assert.equal(draw(text), `<p>${text}</p>`);
  assert.equal(
    draw("결과는**‘보통’**이고 ~~취소~~"),
    "<p>결과는<strong>‘보통’</strong>이고 <del>취소</del></p>",
  );
});

test("주소는 링크가 되고 글자는 그대로다", () => {
  assert.equal(
    draw("https://example.com/a?x=1&y=2 봐 줘"),
    '<p><a href="https://example.com/a?x=1&amp;y=2">https://example.com/a?x=1&amp;y=2</a> 봐 줘</p>',
  );
});

test("붙여 넣은 로그는 표나 목록으로 바뀌지 않고 줄마다 그대로 보인다", () => {
  const log = [
    "2026-12-01 09:00:00 | INFO  | start",
    "2026-12-01 09:00:01 | ERROR | <init> failed: a_b_c [x](y)",
    "    at main(App.java:3)",
    "Caused by: \\n not found",
  ].join("\n");
  assert.equal(read(log), log);
  assert.doesNotMatch(draw(log), /<(?:table|li|code|a)\b/);
});

test("울타리 코드와 목록의 가운데에서 나뉜 조각도 저마다 읽힌다", () => {
  assert.match(draw("```\nfirst"), /<pre><code>first<\/code>/);
  assert.equal(draw("second\n```"), "<p>second\n```</p>");
  assert.match(draw("3) 셋째\n4) 넷째"), />3\) <.*>4\) </);
  assert.match(draw("  - 하위"), /<ul><li>하위<\/li><\/ul>/);
});

test("뒤에 빈칸이 없는 > 는 인용이 아니라 쓴 글자다", () => {
  for (const text of [
    ">_< 힘들어",
    ">= 100 이면 알려줘",
    ">>> print(1)",
    ">>>>>>> feature",
    "앞 줄\n>_< 힘들어",
  ])
    assert.equal(read(text), text);
  assert.doesNotMatch(draw(">_< 힘들어\n>>> print(1)"), /<blockquote>/);
  assert.equal(
    draw("> 받은 말\n>\n> > 앞 말"),
    "<blockquote><p>받은 말</p><blockquote><p>앞 말</p></blockquote></blockquote>",
  );
});

test("그리면서 사라질 글자는 쓴 그대로 둔다", () => {
  for (const text of [
    "`첫 줄\n둘째 줄` 끝",
    "****",
    "***",
    "___",
    "* * *",
    "앞\n****\n뒤",
    "```\n```",
    '[안내](https://example.com "설명")',
    "<https://example.com/x>",
    "홍길동 <hong@example.com>",
    "[전화](tel:010-0000-0000)",
    "| 명령 | 뜻 |\n| --- | --- |\n| `cat a | grep b` | 찾기 |",
    "가 | 나\n--- | ---\n1 | 2 | 3",
  ])
    assert.equal(read(text), text);
  assert.equal(draw("# 제목 #"), "<h1>제목 #</h1>");
  assert.match(draw("```ERROR\nx\n```"), /<pre><code>ERROR\nx<\/code>/);
  assert.equal(draw("---"), "<hr/>");
});

test("목록과 인용 안의 울타리도 글이 사라지지 않고, 그 묶음이 끝나면 코드도 끝난다", () => {
  const code = (text: string) => new RegExp(`<pre><code>${text}</code></pre>`);
  assert.match(
    draw("- ```이 코드 고쳐 줘\n  a = 1\n  ```\n- 다음"),
    code("이 코드 고쳐 줘\na = 1"),
  );
  assert.match(
    draw("> ```이 코드야\n> a = 1\n> ```"),
    code("이 코드야\na = 1"),
  );
  assert.match(draw("- ```\na = 1\n  b\n```\n끝"), code("a = 1\n  b"));
  const quoted = draw("> ```\n> 코드\n- 우유\n이거 사다 줘\n  들여쓴 줄");
  assert.match(quoted, code("코드"));
  assert.match(
    quoted,
    /<li>우유<\/li><\/ul><p>이거 사다 줘\n  들여쓴 줄<\/p>$/,
  );
  assert.match(
    draw("- 가\n  ```\n  코드\n이거 봐 줘"),
    /<pre><code>코드<\/code>.*<p>이거 봐 줘<\/p>$/,
  );
});

test("목록 안에 | 나 물결이 든 줄이 있어도 이어 쓴 글이 항목에 들어가지 않는다", () => {
  for (const middle of ["  A | B 중에", "  ~~~ 음"])
    assert.match(
      draw(`- 비교\n${middle}\n이거 골라 줘`),
      /<\/ul><p>이거 골라 줘<\/p>$/,
    );
});

test("들여쓴 줄의 굵은 글씨도 굵게 보인다", () => {
  assert.equal(
    draw("  **[필수]** 신분증"),
    "<p>  <strong>[필수]</strong> 신분증</p>",
  );
});

test("빈 줄을 여러 개 넣은 간격이 남고, 목록 안의 이어진 줄은 끊기지 않는다", () => {
  assert.equal(draw("가\n\n\n\n나"), "<p>가</p><p> \n </p><p>나</p>");
  assert.equal(draw("가\n\n나\n\n\n"), "<p>가</p><p>나</p>");
  assert.match(
    draw("- 가\n\n\n  - 나"),
    /^<ul>.*<ul><li>나<\/li><\/ul>.*<\/ul>$/,
  );
});

test("인용이나 목록 기호가 수천 번 겹친 줄도 화면을 깨뜨리지 않고 글자로 보인다", () => {
  for (const mark of [">", "> ", "+ ", "> - "]) {
    const text = `${mark.repeat(2000)}끝`;
    assert.equal(read(text), text);
  }
});

test("인용과 목록 안의 `****` 같은 구분선 모양은 글자로 보이고 `---` 만 선이다", () => {
  assert.equal(draw("> ****"), "<blockquote><p>****</p></blockquote>");
  assert.equal(draw("- ****"), "<ul><li>****</li></ul>");
  assert.equal(draw("> * * *"), "<blockquote><p>* * *</p></blockquote>");
  assert.equal(draw("- ___"), "<ul><li>___</li></ul>");
  assert.equal(draw("> ---"), "<blockquote><hr/></blockquote>");
});

test("`>` 만 있는 줄은 빈 인용 상자가 되지 않고 글자로 보인다", () => {
  assert.equal(draw(">"), "<p>&gt;</p>");
  assert.equal(draw("> >"), "<p>&gt; &gt;</p>");
  assert.equal(draw(">\n>"), "<p>&gt;\n&gt;</p>");
  assert.equal(draw("- >"), "<ul><li>&gt;</li></ul>");
  assert.equal(draw("앞\n>\n뒤"), "<p>앞</p><p>&gt;</p><p>뒤</p>");
});

test("그림을 감싼 링크는 바깥 링크 하나만 남는다", () => {
  const image = "![그림](https://example.com/i.png)";
  assert.equal(
    draw(`[${image}](https://example.com/b)`),
    '<p><a href="https://example.com/b">그림</a></p>',
  );
  assert.equal(
    draw(`[**${image}**](https://example.com/b)`),
    '<p><a href="https://example.com/b"><strong>그림</strong></a></p>',
  );
});

test("`<` 로 시작한 글의 대괄호 안 주소에 없던 꺾쇠가 붙지 않는다", () => {
  const text = "<공지> [https://example.com/a]";
  assert.equal(read(text), text);
  assert.match(draw(text), /\[<a href="https:\/\/example\.com\/a">/);
});

test("글자로 둔 울타리 줄은 바로 위의 목록, 인용, 표 안으로 들어가지 않는다", () => {
  for (const above of [
    "- 우유",
    "1. 우유",
    "> 받은 말",
    "| 가 |\n| --- |\n| 1 |",
  ])
    assert.match(
      draw(`${above}\n~~~ 신난다`),
      /<\/(?:ul|ol|blockquote|div)><p>~~~ 신난다<\/p>$/,
    );
  assert.match(draw("- 우유\n```"), /<\/ul><p>```<\/p>$/);
});

test("인용과 목록 안의 제목에 쓴 `#` 이 사라지지 않는다", () => {
  assert.equal(draw("> # 제목 #"), "<blockquote><h1>제목 #</h1></blockquote>");
  assert.equal(draw("- # 제목 ##"), "<ul><li><h1>제목 ##</h1></li></ul>");
  assert.equal(draw("> #"), "<blockquote><p>#</p></blockquote>");
  assert.equal(draw("- ## ##"), "<ul><li>## ##</li></ul>");
  assert.equal(draw("> # C#"), "<blockquote><h1>C#</h1></blockquote>");
});

test("번호 목록에서 닫지 않은 울타리는 뒤의 글까지 코드로 만들지 않는다", () => {
  for (const [indent, after] of [
    ["  ", "다음 글"],
    ["   ", "다음 글"],
    ["  ", "\n다음 글"],
  ]) {
    const html = draw(`1. 가\n${indent}\`\`\`\n${indent}코드\n${after}`);
    assert.match(html, /<pre><code>코드<\/code><\/pre>/);
    assert.match(html, /<p>다음 글<\/p>$/);
  }
  assert.match(
    draw("1. ```\n   코드\n2. 다음 항목"),
    /<code>코드<\/code>.*<span>2\. <\/span><div>다음 항목<\/div>/s,
  );
});

test("목록의 닫지 않은 울타리에 넣는 닫는 줄이 새 코드를 열지 않는다", () => {
  for (const text of [
    "- 가\n\t```\n\t코드\n다음 글",
    "글\n3. ```\n   코드\n다음 글",
    "- 가\n\u3000```\n\u3000코드\n다음 글",
    // 탭으로 연 울타리의 코드 줄을 한 칸만 들여썼다
    "1. 가\n\t```\n 코드\n다음 글",
    "1. 가\n\t```\n\t하나\n 둘\n다음 글",
    "-\t```\n 코드\n다음 글",
    // 마크다운이 들여쓰기로 세지 않는 빈칸으로 시작한다
    "- 가\n  ```\n\u3000\u3000코드\n다음 글",
    "- 가\n  ```\n\u00a0\u00a0코드\n다음 글",
    "- 가\n  ```\n  하나\n\u3000\u3000\n다음 글",
    "- 가\n  ```\n  하나\n \u3000둘\n다음 글",
  ]) {
    assert.match(draw(text), /다음 글/);
    assert.doesNotMatch(draw(text), /<code>[^<]*다음 글/);
  }
});

test("목록의 울타리 안에서 탭과 빈칸을 섞어 들여써도 코드로 남는다", () => {
  for (const text of [
    "1. 가\n   ```\n \t코드\n다음 글",
    "- 가\n\t```\n    코드\n다음 글",
    "- 가\n\t```\n 코드\n\t```\n다음 글",
  ]) {
    assert.match(draw(text), /<code>\s*코드<\/code>/);
    assert.match(draw(text), /<p>다음 글<\/p>$/);
  }
});

test("보내는 중인 말풍선도 같은 모양이다", () => {
  const html = renderToStaticMarkup(
    createElement(OutgoingMessageView, {
      message: { text: "**볼 메일**\n- 하나", items: [], errorMessage: null },
    }),
  );
  assert.match(html, /<strong[^>]*>볼 메일<\/strong>/);
  assert.match(html, /<li[^>]*>하나<\/li>/);
});
