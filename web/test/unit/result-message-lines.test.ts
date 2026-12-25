import assert from "node:assert/strict";
import test from "node:test";
import {
  roomResultExcerpt,
  roomResultLinkKind,
  roomResultOf,
  type RoomResult,
} from "../../src/lib/room.ts";

test("결과 메시지 줄의 링크는 원문, 연결 화면, 승인 자리 세 종류만 그리고 모르는 종류는 글만 남긴다", () => {
  const line = (link: unknown) =>
    ({ type: "FINDING", text: "제목", link }) as Parameters<
      typeof roomResultLinkKind
    >[0];
  assert.equal(
    roomResultLinkKind(
      line({ kind: "ORIGINAL", url: "https://docs.example.test/a" }),
    ),
    "ORIGINAL",
  );
  assert.equal(
    roomResultLinkKind(line({ kind: "ORIGINAL", url: "javascript:alert(1)" })),
    null,
  );
  assert.equal(
    roomResultLinkKind(line({ kind: "CONNECTIONS" })),
    "CONNECTIONS",
  );
  assert.equal(
    roomResultLinkKind(
      line({
        kind: "APPROVAL",
        conversationId: "4f0c8f8e-0000-4000-8000-000000000001",
      }),
    ),
    "APPROVAL",
  );
  assert.equal(roomResultLinkKind(line({ kind: "APPROVAL" })), null);
  assert.equal(
    roomResultLinkKind(line({ kind: "APPROVAL", conversationId: "../admin" })),
    null,
  );
  assert.equal(
    roomResultLinkKind(line({ kind: "MEMORY", url: "/memory?memory=1" })),
    null,
  );
  assert.equal(roomResultLinkKind(line(null)), null);
});

test("모양이 틀린 줄은 빼고 나머지 줄은 읽는다", () => {
  const result = roomResultOf(
    '[결과 메시지] {"v":1,"kind":"CHECK","agent":{"name":"커리어 담당"},"lines":[{"type":"QUESTION","text":"물음"},{"type":3},"글"],"rootExecutionId":5,"detail":""}',
  );
  assert.ok(result !== null && !("unreadable" in result));
  assert.deepEqual(
    result.lines.map((line) => line.text),
    ["물음"],
  );
  assert.equal(result.rootExecutionId, 5);
  assert.equal(result.agent.code, null);
});

test("CHECK_ANSWER 의 앞부분은 첫 선택 카드나 결과 카드 앞까지의 글이고, 카드로 시작하거나 CHECK 이면 빈 글이다", () => {
  const result = (kind: string, detail: string): RoomResult => ({
    v: 1,
    kind,
    agent: { code: null, name: "커리어 담당" },
    lines: [],
    rootExecutionId: 7,
    detail,
  });
  const ask =
    "<ask>\n<question>보낼까요?</question>\n<option>네</option>\n<option>아니요</option>\n</ask>";
  assert.equal(
    roomResultExcerpt(
      result(
        "CHECK_ANSWER",
        `메일을 보냈어요.\n\n- 받는 사람: 합성\n\n${ask}\n\n뒤의 글`,
      ),
    ),
    "메일을 보냈어요.\n\n- 받는 사람: 합성",
  );
  assert.equal(
    roomResultExcerpt(result("CHECK_ANSWER", `${ask}\n\n카드 뒤의 글`)),
    "",
  );
  assert.equal(
    roomResultExcerpt(result("CHECK_ANSWER", "카드 없는 답")),
    "카드 없는 답",
  );
  assert.equal(roomResultExcerpt(result("CHECK", "자세히 보기")), "");
});

test("지켜보기 결과는 작업 번호가 맞을 때만 단추에 쓸 값을 준다", () => {
  const read = (watch: unknown) => {
    const result = roomResultOf(
      `[결과 메시지] ${JSON.stringify({ v: 1, kind: "WATCH", agent: { name: "비서" }, lines: [], rootExecutionId: 5, detail: "", watch })}`,
    );
    assert.ok(result !== null && !("unreadable" in result));
    return result.watch;
  };
  const taskId = "4f0c8f8e-0000-4000-8000-000000000001";
  assert.deepEqual(read({ taskId, halted: true }), { taskId, halted: true });
  assert.deepEqual(read({ taskId }), { taskId, halted: false });
  assert.equal(read({ taskId: "../admin", halted: false }), null);
  assert.equal(read(undefined), null);
});
