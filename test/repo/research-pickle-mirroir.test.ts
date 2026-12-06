// research-pickle 스킬의 mirroir.ts 가 화면 글자를 꺼내고, 빠진 곳을 찾고, 화면을 잇는 규칙을 본다. 실제 미러링은 부르지 않는다.
import assert from "node:assert/strict";
import test from "node:test";
import { mergeScreens, overlaps, screenLines } from "../../.claude/skills/research-pickle/scripts/mirroir.ts";

const RAW = [
  "Screen elements (tap coordinates in points):",
  '- "피클" at (205, 126)',
  '- "어제 이야기한 일정 정리했어요" at (180, 420)',
  '- "확인했어요" at (300, 300)',
  '- "메시지 입력" at (180, 790)',
].join("\n");

test("describe_screen 응답에서 영역 안의 글자만 위에서 아래 순서로 꺼낸다", () => {
  assert.deepEqual(screenLines(RAW, 160, 760), ["확인했어요", "어제 이야기한 일정 정리했어요"]);
});

test("describe_screen 응답에 좌표가 하나도 없으면 형식이 바뀐 것이라 실패한다", () => {
  assert.throws(() => screenLines("화면 글자\n다른 줄", 160, 760), /좌표를 읽지 못했다/);
});

test("위로 넘길 때 앞 화면 맨 위 줄이 새 화면에 있으면 겹친 것으로 본다. 띄어쓰기 차이는 무시한다", () => {
  assert.equal(overlaps(["둘째 메시지입니다", "셋째 메시지입니다"], ["첫째 메시지입니다", "둘째메시지 입니다"], true), true);
  assert.equal(overlaps(["둘째 메시지입니다", "셋째 메시지입니다"], ["영번째 메시지", "첫째 메시지입니다"], true), false);
});

test("아래로 넘길 때는 앞 화면 맨 아래 줄을 본다. 4자 미만의 짧은 줄은 건너뛴다", () => {
  assert.equal(overlaps(["첫째 메시지입니다", "네"], ["첫째 메시지입니다", "넷째 메시지입니다"], false), true);
});

test("위로 넘기며 모은 화면은 예전 것부터 겹친 줄을 지워 잇고, 빠진 곳에는 표시를 넣는다", () => {
  const screens = [
    ["셋째 메시지입니다", "넷째 메시지입니다"],
    ["둘째 메시지입니다", "셋째 메시지입니다"],
    ["영번째 메시지", "첫째 메시지입니다"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set([1]), true), [
    "영번째 메시지",
    "첫째 메시지입니다",
    "--- 빠졌을 수 있음 ---",
    "둘째 메시지입니다",
    "셋째 메시지입니다",
    "넷째 메시지입니다",
  ]);
});
