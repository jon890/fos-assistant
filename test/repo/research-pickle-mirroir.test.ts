// research-pickle 스킬의 mirroir.ts 가 화면 글자를 꺼내고, 빠진 곳을 찾고, 화면을 잇는 규칙을 본다. 실제 미러링은 부르지 않는다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { chmodSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { covered, mergeScreens, ocrLines, overlaps, screenLines } from "../../.claude/skills/research-pickle/scripts/mirroir.ts";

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

test("같은 응답이 되풀이돼도 연속으로 겹친 구간으로 이어 대화를 빠뜨리지 않는다", () => {
  const screens = [
    ["질문", "확인했습니다", "새 질문", "확인했습니다", "다음 답변"],
    ["앞선 내용", "질문", "확인했습니다"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), ["앞선 내용", "질문", "확인했습니다", "새 질문", "확인했습니다", "다음 답변"]);
});

test("새 화면 맨 위의 잘린 말풍선 한 줄은 건너뛰고 잇는다", () => {
  const screens = [
    ["잘린 줄", "둘째 메시지입니다", "셋째 메시지입니다"],
    ["첫째 메시지입니다", "둘째 메시지입니다"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), ["첫째 메시지입니다", "둘째 메시지입니다", "셋째 메시지입니다"]);
});

test("mirroir-mcp 가 응답 없이 끝나면 도구가 오류와 종료 코드 1 로 끝난다", () => {
  const bin = mkdtempSync(join(tmpdir(), "fake-npx-"));
  writeFileSync(join(bin, "npx"), "#!/bin/sh\nsleep 0.2\nexit 1\n");
  chmodSync(join(bin, "npx"), 0o755);
  const script = fileURLToPath(new URL("../../.claude/skills/research-pickle/scripts/mirroir.ts", import.meta.url));
  const result = spawnSync(process.execPath, [script, "call", "status", "{}"], { encoding: "utf8", env: { ...process.env, PATH: `${bin}:${process.env.PATH}` } });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /응답 없이 끝났다/);
});

test("text 와 record 는 넘기는 방법(--swipe 또는 --scroll)을 하나만 받는다. 없거나 둘 다 주면 미러링을 건드리기 전에 사용법 오류로 끝난다", () => {
  const script = fileURLToPath(new URL("../../.claude/skills/research-pickle/scripts/mirroir.ts", import.meta.url));
  for (const args of [
    ["text", "5", "--area", "195,750"],
    ["text", "5", "--area", "195,750", "--swipe", "205,235,560", "--scroll", "205,400,300"],
    ["record", "5"],
    ["record", "5", "--swipe", "205,235,560", "--scroll", "205,400,300"],
  ]) {
    const result = spawnSync(process.execPath, [script, ...args], { encoding: "utf8" });
    assert.equal(result.status, 2, args.join(" "));
    assert.match(result.stderr, /하나만 준다/);
  }
});

test("덮는 창은 화면 요소의 글자가 정확히 같을 때만 떠 있는 것으로 본다. 대화 안에 그 낱말이 섞여 있으면 아니다", () => {
  const sheet = [...RAW.split("\n"), '- "공유하기" at (69, 767)'].join("\n");
  const chat = [...RAW.split("\n"), '- "사진을 공유하기 전에 확인할게요" at (180, 500)'].join("\n");
  assert.equal(covered(sheet, "공유하기"), true);
  assert.equal(covered(chat, "공유하기"), false);
  assert.equal(covered(RAW, "공유하기"), false);
});

test("recognize-text 의 정규화 좌표(원점 왼쪽 아래)를 위에서 아래 순서로 바꾸고, 영역 밖의 머리 막대와 입력 막대 글자는 뺀다", () => {
  const rows = [
    { text: "아래 메시지", boundingBox: [[0.1, 0.3], [0.5, 0.02]] },
    { text: "피클", boundingBox: [[0.4, 0.85], [0.1, 0.02]] },
    { text: "위 메시지", boundingBox: [[0.1, 0.6], [0.5, 0.02]] },
    { text: "메시지 보내기", boundingBox: [[0.1, 0.13], [0.4, 0.02]] },
  ];
  assert.deepEqual(ocrLines(rows), ["피클", "위 메시지", "아래 메시지", "메시지 보내기"]);
  assert.deepEqual(ocrLines(rows, { top: 195, bottom: 750, height: 898 }), ["위 메시지", "아래 메시지"]);
});
