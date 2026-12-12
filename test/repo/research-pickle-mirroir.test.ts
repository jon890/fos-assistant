// research-pickle 스킬의 mirroir.ts 가 화면 글자를 꺼내고, 빠진 곳을 찾고, 화면을 잇는 규칙을 본다. 실제 미러링은 부르지 않는다.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import {
  covered,
  mergeScreens,
  norm,
  ocrLines,
  overlaps,
  liveGroupMembers,
  parseRunSteps,
  recordingFile,
  runWithin,
  screenLines,
  stillFrames,
} from "../../.claude/skills/research-pickle/scripts/mirroir.ts";

const RAW = [
  "Screen elements (tap coordinates in points):",
  '- "피클" at (205, 126)',
  '- "어제 이야기한 일정 정리했어요" at (180, 420)',
  '- "확인했어요" at (300, 300)',
  '- "메시지 입력" at (180, 790)',
].join("\n");

test("describe_screen 응답에서 영역 안의 글자만 위에서 아래 순서로 꺼낸다", () => {
  assert.deepEqual(screenLines(RAW, 160, 760), [
    "확인했어요",
    "어제 이야기한 일정 정리했어요",
  ]);
});

test("describe_screen 응답에 좌표가 하나도 없으면 형식이 바뀐 것이라 실패한다", () => {
  assert.throws(
    () => screenLines("화면 글자\n다른 줄", 160, 760),
    /좌표를 읽지 못했다/,
  );
});

test("위로 넘길 때 앞 화면 맨 위 줄이 새 화면에 있으면 겹친 것으로 본다. 띄어쓰기 차이는 무시한다", () => {
  assert.equal(
    overlaps(
      ["둘째 메시지입니다", "셋째 메시지입니다"],
      ["첫째 메시지입니다", "둘째메시지 입니다"],
      true,
    ),
    true,
  );
  assert.equal(
    overlaps(
      ["둘째 메시지입니다", "셋째 메시지입니다"],
      ["영번째 메시지", "첫째 메시지입니다"],
      true,
    ),
    false,
  );
});

test("아래로 넘길 때는 앞 화면 맨 아래 줄을 본다. 4자 미만의 짧은 줄은 건너뛴다", () => {
  assert.equal(
    overlaps(
      ["첫째 메시지입니다", "네"],
      ["첫째 메시지입니다", "넷째 메시지입니다"],
      false,
    ),
    true,
  );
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
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "앞선 내용",
    "질문",
    "확인했습니다",
    "새 질문",
    "확인했습니다",
    "다음 답변",
  ]);
});

test("겹친 구간에서 OCR 이 한 화면에만 한 줄을 다르게 읽거나 더 읽어도 겹침으로 보고, 표시 없이 잇는다", () => {
  const screens = [
    [
      "넷째 메시지입니다",
      "다섯째 메시지입니다",
      "여섯째 메시지입니다",
      "일곱째 메시지입니다",
      "여덟째 메시지입니다",
    ],
    [
      "첫째 메시지입니다",
      "둘째 메시지입니다",
      "셋째 메시지입니다",
      "넷째 메시지입니다",
      "오후 3:12",
      "다섯째 메시지입니다",
      "여섯째 메시지 입니디",
      "일곱째 메시지입니다",
    ],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "첫째 메시지입니다",
    "둘째 메시지입니다",
    "셋째 메시지입니다",
    "넷째 메시지입니다",
    "오후 3:12",
    "다섯째 메시지입니다",
    "여섯째 메시지 입니디",
    "일곱째 메시지입니다",
    "여덟째 메시지입니다",
  ]);
});

test("겹친 구간에서 다르게 읽은 줄이 너무 많으면 겹침으로 보지 않고 빠졌을 수 있다는 표시를 넣는다", () => {
  const screens = [
    ["가 메시지", "나 메시지", "다 메시지", "라 메시지", "마 메시지"],
    [
      "앞선 메시지",
      "가 메시지",
      "하 메시지",
      "거 메시지",
      "너 메시지",
      "더 메시지",
    ],
  ];
  assert.equal(
    mergeScreens(screens, new Set(), true).includes("--- 빠졌을 수 있음 ---"),
    true,
  );
});

test("이웃 프레임 차이로 멈춘 구간마다 마지막 프레임 하나만 고르고, 넘기는 중의 프레임은 버린다", () => {
  // 프레임 0~2 멈춤, 3 움직임, 4~6 멈춤, 7 움직임, 8 혼자(멈춘 구간이 아님)
  assert.deepEqual(stillFrames([0.1, 0.2, 40, 30, 0.1, 0.3, 25, 30]), [2, 6]);
  assert.deepEqual(stillFrames([0.1, 0.2, 40, 0.5]), [2, 4]);
  assert.deepEqual(stillFrames([40, 30]), []);
});

test("record --orca-scroll 은 좌표와 pages 세 숫자를 받고, 다른 넘기기 방법과 함께 주면 미러링을 건드리기 전에 사용법 오류로 끝난다", () => {
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  const run = (...args: string[]) =>
    spawnSync(process.execPath, [script, "record", ...args], {
      encoding: "utf8",
    });
  const short = run("10", "--orca-scroll", "205,450");
  assert.equal(short.status, 2, short.stderr);
  assert.match(short.stderr, /--orca-scroll 은 숫자 3개를 쉼표로 잇는다/);
  const mixed = run(
    "10",
    "--orca-scroll",
    "205,450,50",
    "--scroll",
    "205,400,450",
  );
  assert.equal(mixed.status, 2, mixed.stderr);
  assert.match(
    mixed.stderr,
    /--run, --swipe, --scroll, --wait 와 함께 주지 않는다/,
  );
  const area = run("10", "--orca-scroll", "205,450,50", "--area", "195,750");
  assert.equal(area.status, 2, area.stderr);
  assert.match(area.stderr, /--area 와 --height 는 함께 준다/);
});

test("맞은 줄이 세 줄 미만이면 앞 화면 끝 줄부터 겹친 구간만 겹침으로 보아, 앞쪽의 반복 인사와 응답에 맞춰 새 대화를 지우지 않는다", () => {
  const screens = [
    ["안녕하세요", "확인했습니다", "이전 대화 마지막"],
    ["이전 대화 마지막", "안녕하세요", "확인했습니다", "새 대화"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), false), [
    "안녕하세요",
    "확인했습니다",
    "이전 대화 마지막",
    "안녕하세요",
    "확인했습니다",
    "새 대화",
  ]);
});

test("새 화면 맨 위의 잘린 말풍선 한 줄은 건너뛰고 잇는다", () => {
  const screens = [
    ["잘린 줄", "둘째 메시지입니다", "셋째 메시지입니다"],
    ["첫째 메시지입니다", "둘째 메시지입니다"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "첫째 메시지입니다",
    "둘째 메시지입니다",
    "셋째 메시지입니다",
  ]);
});

test("OCR 이 같은 줄을 공백, 물결표, 가운뎃점, 전각 글자만 다르게 읽어도 겹친 줄로 보고, 이은 결과에는 원래 줄을 쓴다", () => {
  assert.equal(norm("16:50 ~"), norm("16:50~"));
  assert.equal(norm("오늘 · 일정"), norm("오늘ㆍ일정"));
  assert.equal(norm("ＡＢＣ 123"), norm("ABC123"));
  assert.notEqual(norm("16:50 ~"), norm("16:51 ~"));
  const screens = [
    ["회의 16:50~", "장소를 정했어요", "다음 메시지입니다"],
    ["앞선 메시지입니다", "회의 16:50 ~", "장소를 정했어요."],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "앞선 메시지입니다",
    "회의 16:50 ~",
    "장소를 정했어요.",
    "다음 메시지입니다",
  ]);
  assert.equal(
    overlaps(["회의 16:50 ~", "둘째"], ["앞선 줄", "회의 16:50~"], true),
    true,
  );
});

test("한 글자 다른 줄은 같은 줄로 보지 않고 빠졌을 수 있다는 표시를 넣는다", () => {
  const screens = [
    ["회의 16:51", "다음 메시지입니다"],
    ["앞선 메시지입니다", "회의 16:50"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "앞선 메시지입니다",
    "회의 16:50",
    "--- 빠졌을 수 있음 ---",
    "회의 16:51",
    "다음 메시지입니다",
  ]);
});

test("기호만 있는 줄끼리 맞은 것은 겹침으로 보지 않아 대화를 지우지 않는다", () => {
  const screens = [
    ["~", "새 메시지입니다"],
    ["앞선 메시지입니다", "·"],
  ];
  assert.deepEqual(mergeScreens(screens, new Set(), true), [
    "앞선 메시지입니다",
    "·",
    "--- 빠졌을 수 있음 ---",
    "~",
    "새 메시지입니다",
  ]);
});

test("ocr 에 상대 경로 폴더를 주면 절대 경로로 바꿔 recognize-text 에 넘기고, 기호만 다르게 읽은 프레임을 표시 없이 잇는다", () => {
  const work = mkdtempSync(join(tmpdir(), "ocr-relative-"));
  const bin = join(work, "bin");
  mkdirSync(bin);
  // 가짜 npx: 실제 recognize-text 처럼 /tmp 에서 돌고, 받은 이미지 경로 옆의 .json 을 OCR 결과로 내보낸다
  writeFileSync(
    join(bin, "npx"),
    '#!/bin/sh\ncase "$4" in /*) ;; *) echo "절대 경로가 아니다: $4" >&2; exit 1;; esac\ncat "${4%.png}.json"\n',
  );
  chmodSync(join(bin, "npx"), 0o755);
  const frames = join(work, "frames");
  mkdirSync(frames);
  const row = (text: string, y: number) => ({
    text,
    boundingBox: [
      [0.1, y],
      [0.5, 0.02],
    ],
  });
  // 위쪽(예전) 내용으로 넘기며 찍은 두 프레임이다
  writeFileSync(join(frames, "0001.png"), "");
  writeFileSync(
    join(frames, "0001.json"),
    JSON.stringify([row("회의 16:50~", 0.7), row("다음 메시지입니다", 0.5)]),
  );
  writeFileSync(join(frames, "0002.png"), "");
  writeFileSync(
    join(frames, "0002.json"),
    JSON.stringify([row("앞선 메시지입니다", 0.7), row("회의 16:50 ~", 0.5)]),
  );
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  const result = spawnSync(process.execPath, [script, "ocr", "frames"], {
    cwd: work,
    encoding: "utf8",
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}` },
  });
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /빠졌을 수 있는 곳 0/);
  assert.equal(
    readFileSync(join(frames, "all.txt"), "utf8"),
    "앞선 메시지입니다\n회의 16:50 ~\n다음 메시지입니다\n",
  );
});

test("mirroir-mcp 가 응답 없이 끝나면 도구가 오류와 종료 코드 1 로 끝난다", () => {
  const bin = mkdtempSync(join(tmpdir(), "fake-npx-"));
  writeFileSync(join(bin, "npx"), "#!/bin/sh\nsleep 0.2\nexit 1\n");
  chmodSync(join(bin, "npx"), 0o755);
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  const result = spawnSync(process.execPath, [script, "call", "status", "{}"], {
    encoding: "utf8",
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}` },
  });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /응답 없이 끝났다/);
});

test("text 와 record 는 넘기는 방법(--swipe 또는 --scroll)을 하나만 받는다. 없거나 둘 다 주면 미러링을 건드리기 전에 사용법 오류로 끝난다", () => {
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  for (const args of [
    ["text", "5", "--area", "195,750"],
    [
      "text",
      "5",
      "--area",
      "195,750",
      "--swipe",
      "205,235,560",
      "--scroll",
      "205,400,300",
    ],
    ["record", "5"],
    ["record", "5", "--swipe", "205,235,560", "--scroll", "205,400,300"],
  ]) {
    const result = spawnSync(process.execPath, [script, ...args], {
      encoding: "utf8",
    });
    assert.equal(result.status, 2, args.join(" "));
    assert.match(result.stderr, /하나만 준다/);
  }
});

test("덮는 창은 화면 요소의 글자가 정확히 같을 때만 떠 있는 것으로 본다. 대화 안에 그 낱말이 섞여 있으면 아니다", () => {
  const sheet = [...RAW.split("\n"), '- "공유하기" at (69, 767)'].join("\n");
  const chat = [
    ...RAW.split("\n"),
    '- "사진을 공유하기 전에 확인할게요" at (180, 500)',
  ].join("\n");
  assert.equal(covered(sheet, "공유하기"), true);
  assert.equal(covered(chat, "공유하기"), false);
  assert.equal(covered(RAW, "공유하기"), false);
});

test("recognize-text 의 정규화 좌표(원점 왼쪽 아래)를 위에서 아래 순서로 바꾸고, 영역 밖의 머리 막대와 입력 막대 글자는 뺀다", () => {
  const rows = [
    {
      text: "아래 메시지",
      boundingBox: [
        [0.1, 0.3],
        [0.5, 0.02],
      ],
    },
    {
      text: "피클",
      boundingBox: [
        [0.4, 0.85],
        [0.1, 0.02],
      ],
    },
    {
      text: "위 메시지",
      boundingBox: [
        [0.1, 0.6],
        [0.5, 0.02],
      ],
    },
    {
      text: "메시지 보내기",
      boundingBox: [
        [0.1, 0.13],
        [0.4, 0.02],
      ],
    },
  ];
  assert.deepEqual(ocrLines(rows), [
    "피클",
    "위 메시지",
    "아래 메시지",
    "메시지 보내기",
  ]);
  assert.deepEqual(ocrLines(rows, { top: 195, bottom: 750, height: 898 }), [
    "위 메시지",
    "아래 메시지",
  ]);
});

test("record --run 의 글을 ; 와 줄바꿈으로 나눠 mirror.ts 동작과 wait 로 바꾸고, 빈 동작은 건너뛴다", () => {
  assert.deepEqual(
    parseRunSteps(
      "tap 140 838; wait 1500;\n key 53 cmd ;; trackpad 205 400 -450",
    ),
    [
      { kind: "mirror", args: ["tap", "140", "838"] },
      { kind: "wait", ms: 1500 },
      { kind: "mirror", args: ["key", "53", "cmd"] },
      { kind: "mirror", args: ["trackpad", "205", "400", "-450"] },
    ],
  );
});

test("record --run 은 녹화를 켜기 전에 받지 않는 명령, 숫자가 아닌 인자, 빈 동작을 사용법 오류로 막는다", () => {
  assert.throws(() => parseRunSteps("see explore-1"), /만 받는다/);
  assert.throws(() => parseRunSteps("tap 140 abc"), /숫자다/);
  assert.throws(() => parseRunSteps("tap"), /인자가 없다/);
  assert.throws(() => parseRunSteps("wait"), /하나를 받는다/);
  assert.throws(() => parseRunSteps("wait -5"), /0 이상/);
  assert.throws(() => parseRunSteps(" ; \n "), /동작이 없다/);
});

test("stop_recording 응답에서 녹화 파일 경로를 꺼내고, 경로가 없으면 없다고 돌려준다", () => {
  assert.equal(
    recordingFile("Recording saved to: /tmp/mirroir rec/2026-12-10.mov"),
    "/tmp/mirroir rec/2026-12-10.mov",
  );
  assert.equal(
    recordingFile("Recording stopped but no file was produced"),
    undefined,
  );
});

test("record --run 을 넘기기 횟수나 --scroll, --wait 와 함께 주거나 동작이 틀리면 미러링을 건드리기 전에 사용법 오류로 끝난다", () => {
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  for (const [args, message] of [
    [["record", "5", "--run", "tap 1 2"], /함께 주지 않는다/],
    [
      ["record", "--run", "tap 1 2", "--scroll", "205,400,300"],
      /함께 주지 않는다/,
    ],
    [["record", "--run", "tap 1 2", "--wait", "10"], /함께 주지 않는다/],
    [["record", "--run", "see a"], /만 받는다/],
    [["record", "--run", "tap 1 2", "--timeout", "0"], /0 보다 크다/],
  ] as const) {
    const result = spawnSync(process.execPath, [script, ...args], {
      encoding: "utf8",
    });
    assert.equal(result.status, 2, args.join(" "));
    assert.match(result.stderr, message);
  }
});

test("record --run 의 동작이 --timeout 안에 끝나지 않으면 남은 동작을 멈추고 녹화를 끈 뒤 녹화 파일을 남기고 1 로 끝난다", () => {
  // 가짜 mirroir-mcp 는 녹화 시작과 종료에만 답하고, 종료 때 미리 만든 녹화 파일 경로를 돌려준다
  const bin = mkdtempSync(join(tmpdir(), "fake-npx-"));
  const mov = join(bin, "recording.mov");
  writeFileSync(mov, "");
  writeFileSync(
    join(bin, "npx"),
    `#!/usr/bin/env node
const rl = require("node:readline").createInterface({ input: process.stdin });
rl.on("line", (line) => {
  const m = JSON.parse(line);
  if (m.id === undefined) return;
  const text = m.params?.name === "stop_recording" ? "Recording saved to: ${mov}" : "ok";
  process.stdout.write(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: { content: [{ type: "text", text }] } }) + "\\n");
});
`,
  );
  chmodSync(join(bin, "npx"), 0o755);
  const script = fileURLToPath(
    new URL(
      "../../.claude/skills/research-pickle/scripts/mirroir.ts",
      import.meta.url,
    ),
  );
  const result = spawnSync(
    process.execPath,
    [
      script,
      "record",
      "--run",
      "wait 100; wait 5000; tap 1 2",
      "--timeout",
      "1",
    ],
    {
      encoding: "utf8",
      env: { ...process.env, PATH: `${bin}:${process.env.PATH}` },
    },
  );
  assert.equal(result.status, 1, result.stderr);
  assert.match(
    result.stderr,
    /1초 제한 안에 동작이 끝나지 않아 wait 5000 부터 멈췄다/,
  );
  assert.match(result.stderr, /녹화 파일을 남긴다: .*recording\.mov/);
  assert.equal(existsSync(mov), true);
});

test("record --run 의 동작이 시간 제한을 넘기면 동작이 띄운 하위 프로세스까지 끄고, 그 뒤에는 입력이 더 일어나지 않는다", async () => {
  // mirror.ts 가 mirror.swift 바이너리를 자식으로 띄우는 구조를 흉내 낸다. 손자가 1초 뒤 파일을 쓰면 입력이 남은 것이다
  const dir = mkdtempSync(join(tmpdir(), "run-within-"));
  const marker = join(dir, "late-input");
  const grandchild = `setTimeout(() => require("node:fs").writeFileSync(${JSON.stringify(marker)}, "x"), 1000)`;
  const parent = `require("node:child_process").spawnSync(process.execPath, ["-e", ${JSON.stringify(grandchild)}])`;
  await assert.rejects(
    runWithin(process.execPath, ["-e", parent], 300, "가짜 입력"),
    /제한 시간 안에 끝나지 않아 껐다/,
  );
  await new Promise((resolve) => setTimeout(resolve, 1500));
  assert.equal(existsSync(marker), false);
});

test("시간 안에 끝난 동작은 성공하고, 실패한 동작은 오류 글을 붙여 실패한다", async () => {
  await runWithin(process.execPath, ["-e", ""], 5000, "빈 동작");
  await assert.rejects(
    runWithin(
      process.execPath,
      ["-e", "console.error('입력 거절'); process.exit(3)"],
      5000,
      "거절 동작",
    ),
    /거절 동작 실패: 입력 거절/,
  );
});

test("프로세스 그룹에 남은 것을 볼 때 좀비(끝났지만 회수되지 않은 프로세스)와 다른 그룹은 빼고 도는 프로세스만 센다", () => {
  const ps = [
    "  101   100 S",
    "  102   100 Z",
    "  100   100 Zs",
    "  200   200 R",
    "",
  ].join("\n");
  assert.deepEqual(liveGroupMembers(ps, 100), [101]);
  assert.deepEqual(
    liveGroupMembers(["  102   100 Z", "  100   100 Z+"].join("\n"), 100),
    [],
  );
});
