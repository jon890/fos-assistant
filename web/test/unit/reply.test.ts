import assert from "node:assert/strict";
import test from "node:test";
import {
  excerptOf,
  replyRequestOf,
  replyTargetOf,
  versionOf,
} from "../../src/lib/reply.ts";

const answer = {
  id: 7,
  role: "ASSISTANT" as const,
  content: "\n첫 줄\n\n둘째 줄\n셋째 줄",
  artifacts: [
    { path: "generated/고양이.png", deleted: false, kind: "IMAGE" },
    { path: "generated/강아지.png", deleted: true, kind: "IMAGE" },
    { path: "page.html", deleted: false, kind: "HTML" },
  ],
};

test("상자 글은 빈 줄을 뺀 앞 두 줄이고 줄마다 200자에서 자른다", () => {
  assert.equal(excerptOf(answer.content), "첫 줄\n둘째 줄");
  assert.equal(excerptOf("가".repeat(201)), `${"가".repeat(200)}…`);
});

test("글을 집으면 메시지 전체와 그 안의 그림을, 그림을 집으면 그 한 장만 담는다", () => {
  const whole = replyTargetOf(answer);
  assert.deepEqual(
    whole?.images.map((image) => [image.path, image.deleted]),
    [
      ["generated/고양이.png", false],
      ["generated/강아지.png", true],
    ],
  );
  assert.deepEqual(replyRequestOf(whole!), {
    messageId: 7,
    attachmentId: null,
    imagePath: null,
  });

  const one = replyTargetOf(answer, { imagePath: "generated/고양이.png" });
  assert.deepEqual(
    one?.images.map((image) => image.path),
    ["generated/고양이.png"],
  );
  assert.deepEqual(replyRequestOf(one!), {
    messageId: 7,
    attachmentId: null,
    imagePath: "generated/고양이.png",
  });
});

test("사진 한 장을 집으면 그 사진만 담는다", () => {
  const mine = {
    id: 3,
    role: "USER" as const,
    content: "신발",
    attachments: [
      { id: 10, visible: true },
      { id: 11, visible: false },
    ],
  };
  const picked = replyTargetOf(mine, { attachmentId: 11 });
  assert.deepEqual(picked?.images, [
    { kind: "ATTACHMENT", path: null, attachmentId: 11, deleted: true },
  ]);
});

test("저장되지 않은 줄, 알림 줄, 끼워 넣은 글은 집지 않는다", () => {
  assert.equal(replyTargetOf({ ...answer, id: "assistant-1" }), null);
  assert.equal(replyTargetOf({ id: 1, role: "SYSTEM", content: "알림" }), null);
  assert.equal(
    replyTargetOf({
      id: 2,
      role: "USER",
      content: "끼움",
      steer: { state: "DELIVERED" },
    }),
    null,
  );
});

test("다시 만든 답의 이전 버전이면 묶음과 자리를 낸다", () => {
  const messages = [
    { id: 1, replacesMessageId: null },
    { id: 2, replacesMessageId: null },
    { id: 5, replacesMessageId: 2 },
    { id: 9, replacesMessageId: 5 },
  ];
  assert.deepEqual(versionOf(messages, 5), { slotId: 2, index: 1 });
  assert.deepEqual(versionOf(messages, 2), { slotId: 2, index: 0 });
  assert.equal(versionOf(messages, 1), null);
});

test("상자 글은 결과 블록을 제목 한 줄로 바꾸고 선택 카드 블록은 뺀다", () => {
  const answer = [
    "이번 달 47,800원 썼어요.",
    '<result title="11월 &quot;올리브영&quot; 결제" total="47,800원">',
    '<item value="47,800원">올리브영 강남점</item>',
    "</result>",
    "<ask>",
    '<question header="다음">무엇을 볼까?</question>',
    "<option>지난달</option>",
    "</ask>",
  ].join("\n");
  assert.equal(
    excerptOf(answer),
    '이번 달 47,800원 썼어요.\n11월 "올리브영" 결제',
  );
});

test("선택 카드 블록뿐인 답은 첫 질문의 이름표나 묻는 문장이다", () => {
  assert.equal(
    excerptOf(
      '<ask>\n<question header="점심">무엇을 먹을까?</question>\n<option>국밥</option>\n</ask>',
    ),
    "점심",
  );
  assert.equal(
    excerptOf("<ask>\n<question>무엇을 먹을까?</question>\n</ask>"),
    "무엇을 먹을까?",
  );
});

test("결과 블록이 어긋나도 제목 속성을 자르지 않고 쓰며, 빈 제목은 줄을 남기지 않는다", () => {
  // 서버 ReplyViewsTest 와 같은 입력이다. 보내기 전 인용 상자와 보낸 뒤 상자가 같아야 한다.
  const broken = `결론.\n<result title="${"가".repeat(61)}">\n<p>낯선 줄</p>\n</result>`;
  assert.equal(excerptOf(broken), `결론.\n${"가".repeat(61)}`);
  assert.equal(
    excerptOf('결론.\n<result title=" ">\n<item>항목</item>\n</result>\n뒤 글'),
    "결론.\n뒤 글",
  );
});

test("같은 이름의 속성이 두 번이면 서버와 같이 마지막 값을 제목으로 쓴다", () => {
  assert.equal(
    excerptOf('<result title="앞" title="뒤">\n<item>항목</item>\n</result>'),
    "뒤",
  );
});

test("기본 대화의 결과 메시지를 집으면 JSON 이 아니라 읽을 수 있는 글이 앞부분이다", () => {
  const result = {
    id: 21,
    role: "SYSTEM" as const,
    content:
      '[결과 메시지] {"v":1,"kind":"CHECK","agent":{"name":"커리어 담당"},"lines":[{"type":"QUESTION","text":"면접 날짜를 알려 주세요"}],"detail":"자세히"}',
  };
  assert.equal(
    replyTargetOf(result)?.excerpt,
    "커리어 담당의 결과\n면접 날짜를 알려 주세요",
  );
  assert.equal(
    replyTargetOf({
      id: 22,
      role: "SYSTEM" as const,
      content: "[결과 메시지] {깨진",
    })?.excerpt,
    "결과를 보이지 못했어요",
  );
  assert.equal(
    replyTargetOf({
      id: 23,
      role: "SYSTEM" as const,
      content: "살펴봤지만 새로 알릴 것이 없어요",
    }),
    null,
  );
});

test("비서의 제안으로 시작한 내 글을 집으면 머리와 근거를 떼고 목표 글부터 보인다", () => {
  // 서버 ReplyViewsTest 와 같은 입력이다. 보내기 전 인용 상자와 보낸 뒤 상자가 같아야 한다.
  const excerpt = (content: string, role: "USER" | "ASSISTANT" = "USER") =>
    replyTargetOf({ id: 31, role, content })?.excerpt;
  const suggested =
    "비서의 제안\n교환 기한이 금요일이에요\n\n교환 방법을 확인해 줘\n\n이렇게 해 줘\n1) 조건 보기";
  assert.equal(excerpt(suggested), "교환 방법을 확인해 줘\n이렇게 해 줘");
  assert.equal(
    excerpt("비서의 제안\n근거\n\n목표 첫 줄\n목표 둘째 줄"),
    "목표 첫 줄\n목표 둘째 줄",
  );
  // 사용자 글의 머리라서 비서의 답은 떼지 않는다.
  assert.equal(
    excerpt(suggested, "ASSISTANT"),
    "비서의 제안\n교환 기한이 금요일이에요",
  );
});

test("제안의 꼴이 아닌 내 글은 앞 두 줄을 그대로 보인다", () => {
  for (const [content, expected] of [
    // 근거 없이 저장된 옛 제안은 머리 없이 목표 글과 단계만 보낸다.
    [
      "교환 방법을 확인해 줘\n\n이렇게 해 줘\n1) 조건 보기",
      "교환 방법을 확인해 줘\n이렇게 해 줘",
    ],
    ["내일 날씨 알려 줘", "내일 날씨 알려 줘"],
    // 사용자가 직접 쓴 글이다.
    ["비서의 제안", "비서의 제안"],
    ["비서의 제안\n그게 뭐야?\n알려 줘", "비서의 제안\n그게 뭐야?"],
  ])
    assert.equal(
      replyTargetOf({ id: 32, role: "USER", content })?.excerpt,
      expected,
    );
});
