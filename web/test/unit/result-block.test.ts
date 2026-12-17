import assert from "node:assert/strict";
import test from "node:test";
import {
  deltaDirection,
  parseResult,
  resultLayout,
  type ResultBlock,
} from "../../src/lib/result-block.ts";

const RECEIPT = [
  '<result title="11월 올리브영 결제" total="47,800원" delta="+12,300원" since="지난달">',
  '<item emoji="🧴" note="11월 3일" value="23,400원">올리브영 강남점</item>',
  '<item note="11월 12일" value="15,200원">올리브영 온라인몰</item>',
  '<item note="11월 25일" value="9,200원">올리브영 역삼점</item>',
  "</result>",
].join("\n");

/** 항목 줄로 블록을 만든다. 읽지 못하면 테스트가 실패한다 */
function block(open: string, items: string[]): ResultBlock {
  const parsed = parseResult([open, ...items, "</result>"].join("\n"));
  assert.ok(parsed, "블록을 읽지 못했다");
  return parsed;
}

const valued = (count: number) =>
  Array.from(
    { length: count },
    (_, index) => `<item value="${index + 1}원">항목 ${index + 1}</item>`,
  );
const plain = (count: number) =>
  Array.from(
    { length: count },
    (_, index) => `<item note="설명">빈 항목 ${index + 1}</item>`,
  );

test("표시 기준이 없는 예전 영수증 블록을 읽는다", () => {
  assert.deepEqual(parseResult(RECEIPT), {
    title: "11월 올리브영 결제",
    focus: null,
    total: "47,800원",
    delta: "+12,300원",
    since: "지난달",
    items: [
      {
        label: "올리브영 강남점",
        note: "11월 3일",
        value: "23,400원",
        emoji: "🧴",
        href: null,
        resume: null,
        image: null,
      },
      {
        label: "올리브영 온라인몰",
        note: "11월 12일",
        value: "15,200원",
        emoji: null,
        href: null,
        resume: null,
        image: null,
      },
      {
        label: "올리브영 역삼점",
        note: "11월 25일",
        value: "9,200원",
        emoji: null,
        href: null,
        resume: null,
        image: null,
      },
    ],
  });
});

test("값이 있는 항목 수로 영수증, 접힌 내역, 줄 목록을 고른다", () => {
  assert.equal(resultLayout(parseResult(RECEIPT)!), "receipt");
  assert.equal(
    resultLayout(block('<result title="다섯">', valued(5))),
    "receipt",
  );
  assert.equal(
    resultLayout(block('<result title="여섯">', valued(6))),
    "folded",
  );
  assert.equal(
    resultLayout(block('<result title="브리핑">', plain(3))),
    "lines",
  );
  // 값이 섞이면 값이 있는 항목 수로 고르고, 값이 없는 항목은 값 칸이 빈 줄로 남는다.
  const mixed = block('<result title="섞임">', [...valued(2), ...plain(5)]);
  assert.equal(resultLayout(mixed), "receipt");
  assert.equal(mixed.items.at(-1)?.value, null);
});

test("내역을 먼저 보여 달라는 블록은 항목에 값이 없어도 내역 목록으로 고른다", () => {
  const result = block('<result title="주문" focus="list">', plain(6));
  assert.equal(result.focus, "list");
  assert.equal(resultLayout(result), "list");
});

test("합계가 있는 총액 블록은 항목이 한 건이어도 접힌 카드로 고른다", () => {
  const result = block(
    '<result title="주문" focus="total" total="1원">',
    valued(1),
  );
  assert.equal(result.focus, "total");
  assert.equal(resultLayout(result), "folded");
});

test("모르는 표시 기준이거나 총액의 합계가 빠지면 예전처럼 값이 있는 항목 수를 센다", () => {
  const unknown = block('<result title="주문" focus="other">', valued(6));
  assert.equal(unknown.focus, null);
  assert.equal(resultLayout(unknown), "folded");
  assert.equal(
    resultLayout(block('<result title="주문" focus="total">', valued(3))),
    "receipt",
  );
});

test("구조가 어긋나거나 숫자 칸이 상한을 넘으면 읽지 않는다", () => {
  assert.equal(
    parseResult(RECEIPT.replace(' title="11월 올리브영 결제"', "")),
    null,
  );
  assert.equal(
    parseResult(
      RECEIPT.replace(
        '<item note="11월 12일"',
        '<p>낯선 줄</p>\n<item note="11월 12일"',
      ),
    ),
    null,
  );
  assert.equal(
    parseResult(
      '<result title="빈 이름">\n<item value="1원"> </item>\n</result>',
    ),
    null,
  );
  assert.equal(parseResult('<result title="항목 없음">\n</result>'), null);
  assert.equal(
    parseResult(
      ['<result title="많음">', ...valued(51), "</result>"].join("\n"),
    ),
    null,
  );
  assert.equal(
    parseResult(
      RECEIPT.replace('value="9,200원"', `value="${"9".repeat(41)}"`),
    ),
    null,
  );
  assert.equal(
    parseResult(
      RECEIPT.replace('total="47,800원"', `total="${"4".repeat(41)}"`),
    ),
    null,
  );
  assert.equal(
    parseResult(
      RECEIPT.replace('delta="+12,300원"', `delta="+${"1".repeat(40)}"`),
    ),
    null,
  );
  assert.equal(parseResult(RECEIPT.replace("</result>", "")), null);
});

test("글 칸이 상한을 넘으면 자르고 말줄임표를 붙인다", () => {
  const long = block(
    `<result title="${"제".repeat(61)}" delta="+1" since="${"달".repeat(21)}">`,
    [`<item note="${"설".repeat(161)}">${"이".repeat(121)}</item>`],
  );
  assert.equal(long.title, `${"제".repeat(60)}…`);
  assert.equal(long.since, `${"달".repeat(20)}…`);
  assert.equal(long.items[0].label, `${"이".repeat(120)}…`);
  assert.equal(long.items[0].note, `${"설".repeat(160)}…`);
});

test("글 칸은 코드 포인트로 세어 이모지를 반으로 자르지 않는다", () => {
  const parsed = block(`<result title="${"가".repeat(59)}🧴🧴">`, [
    "<item>항목</item>",
  ]);
  assert.equal(parsed.title, `${"가".repeat(59)}🧴…`);
});

test("어긋난 이모지는 그 이모지만 버리고 블록은 읽는다", () => {
  const parsed = block('<result title="이모지">', [
    '<item emoji="ab">글자</item>',
    '<item emoji="🧴🧴">둘</item>',
    '<item emoji="☀️">하나</item>',
  ]);
  assert.deepEqual(
    parsed.items.map((item) => item.emoji),
    [null, null, "☀️"],
  );
});

test("차이가 없으면 비교 대상도 버리고, 이스케이프를 푼다", () => {
  const parsed = block(
    '<result title="A &amp; B &quot;결제&quot;" since="지난달">',
    ["<item>&lt;매장&gt;</item>"],
  );
  assert.equal(parsed.title, 'A & B "결제"');
  assert.equal(parsed.since, null);
  assert.equal(parsed.items[0].label, "<매장>");
});

test("차이의 방향은 첫 글자로만 본다", () => {
  assert.equal(deltaDirection("+12,300원"), "up");
  assert.equal(deltaDirection("-3,000원"), "down");
  assert.equal(deltaDirection("−3,000원"), "down");
  assert.equal(deltaDirection("변화 없음"), null);
});

test("항목 이름의 긴 마크다운 링크는 보이는 글만 자르고 주소는 그대로 둔다", () => {
  const url = `https://example.com/${"a".repeat(150)}`;
  const parsed = block('<result title="아침 브리핑">', [
    `<item emoji="🪙" note="이번 주 소식">[주간 분배금 공시](${url})</item>`,
  ]);
  assert.equal(parsed.items[0].label, "주간 분배금 공시");
  assert.equal(parsed.items[0].href, url);
  assert.equal(parsed.items[0].note, "이번 주 소식");
});

test("주소 안의 U+0085 도 서버와 같이 링크 주소로 남긴다", () => {
  const url = "https://example.com/\u0085a";
  const parsed = block('<result title="아침 브리핑">', [
    `<item>[글](${url})</item>`,
  ]);
  assert.equal(parsed.items[0].label, "글");
  assert.equal(parsed.items[0].href, url);
});

test("이름 안의 마크다운 글이 120자를 넘으면 글만 자르고 주소는 남긴다", () => {
  const url = "https://example.com/article";
  const parsed = block('<result title="아침 브리핑">', [
    `<item>[${"가".repeat(121)}](${url})</item>`,
  ]);
  assert.equal(parsed.items[0].label, `${"가".repeat(120)}…`);
  assert.equal(parsed.items[0].href, url);
});

test("href 속성이 있으면 그 주소를 쓰고 이름에 같이 있는 마크다운은 글만 남긴다", () => {
  const parsed = block('<result title="아침 브리핑">', [
    '<item href="https://example.com/from-attr">[보이는 이름](https://example.com/from-markdown)</item>',
    '<item href="https://example.com/a?x=1&amp;y=2">속성 주소</item>',
  ]);
  assert.equal(parsed.items[0].label, "보이는 이름");
  assert.equal(parsed.items[0].href, "https://example.com/from-attr");
  assert.equal(parsed.items[1].href, "https://example.com/a?x=1&y=2");
});

test("http 와 https 가 아니거나 2000자를 넘는 주소는 링크 없이 글만 남긴다", () => {
  const tooLong = `https://example.com/${"a".repeat(2000)}`;
  const exact = `https://example.com/${"b".repeat(2000 - "https://example.com/".length)}`;
  const parsed = block('<result title="아침 브리핑">', [
    '<item href="javascript:alert(1)">스크립트</item>',
    '<item href="ftp://example.com/a">파일 주소</item>',
    `<item href="${tooLong}">너무 긴 주소</item>`,
    `<item href="${exact}">딱 2000자</item>`,
    '<item href="javascript:alert(1)">[보이는 이름](https://example.com/from-markdown)</item>',
    '<item note="[설명](https://example.com/note)">설명은 링크가 아니다</item>',
  ]);
  assert.equal(parsed.items[0].href, null);
  assert.equal(parsed.items[0].label, "스크립트");
  assert.equal(parsed.items[1].href, null);
  assert.equal(parsed.items[2].href, null);
  assert.equal(parsed.items[2].label, "너무 긴 주소");
  assert.equal(parsed.items[3].href, exact);
  assert.equal(Array.from(exact).length, 2000);
  assert.equal(parsed.items[4].label, "보이는 이름");
  assert.equal(parsed.items[4].href, null);
  assert.equal(parsed.items[5].note, "[설명](https://example.com/note)");
  assert.equal(parsed.items[5].href, null);
});

test("항목의 resume 속성은 r 뒤 숫자일 때만 읽는다", () => {
  const parsed = block('<result title="아침 브리핑">', [
    '<item resume="r1" note="로그인에서 멈췄어요">두유 주문</item>',
    '<item resume="x">모양이 틀림</item>',
    '<item resume="r1234">숫자가 너무 김</item>',
    "<item>보통 줄</item>",
  ]);
  assert.deepEqual(
    parsed.items.map((item) => item.resume),
    ["r1", null, null, null],
  );
});

test("항목의 image 속성은 https 주소일 때만 사진 칸으로 읽고 글자를 바꾸지 않는다", () => {
  const parsed = block('<result title="청소기 후보">', [
    '<item image="https://img.example.com/a.jpg?w=1&amp;h=2" value="199,000원">청소기 A</item>',
    '<item image=" https://img.example.com/b.jpg ">앞뒤 공백</item>',
    '<item image="http://img.example.com/c.jpg">http 주소</item>',
    '<item image="javascript:alert(1)">스크립트</item>',
    `<item image="https://img.example.com/${"a".repeat(2000)}">너무 긴 주소</item>`,
    "<item>사진 칸 없음</item>",
  ]);
  assert.deepEqual(
    parsed.items.map((item) => item.image),
    [
      "https://img.example.com/a.jpg?w=1&h=2",
      "https://img.example.com/b.jpg",
      null,
      null,
      null,
      null,
    ],
  );
});
