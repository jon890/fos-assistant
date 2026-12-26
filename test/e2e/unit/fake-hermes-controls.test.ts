import assert from "node:assert/strict";
import test from "node:test";
import { FAKE_DASHBOARD_TOKEN, startFakeHermes } from "../fake-hermes.ts";
import { readFileSync } from "node:fs";
import {
  ASSISTANT_NAME_HEADER,
  DELEGATION_TARGETS_HEADER,
  DELEGATION_TARGETS_TRUNCATED,
  MODEL_GUIDE_HEADERS,
  splitArtifactPreamble,
  withoutAssistantName,
  withoutDelegationTargets,
  withoutResponseGuide,
  withoutTurnDate,
  TASK_STEPS_GUIDE_HEADER,
  TASK_STEPS_GUIDE_LAST_LINE,
  withoutTaskStepsGuide,
  OPEN_WORK_HEADER,
  withoutOpenWork,
} from "../fake-hermes/scenario-fixtures.ts";

const RESPONSE_GUIDE = "# 답변 형식\n\n표 형식 안내";
const RESULT_BLOCK_GUIDE =
  '# 정리된 결과\n\n결과 블록 안내\n<result title="예시">\n<item value="1원">항목</item>\n</result>';
const TOOL_CALL_GUIDE = "# 도구 호출\n\n로컬 MCP 도구 단건 호출 안내";
const TOOL_FAILURE_GUIDE =
  "# 도구가 실패했을 때\n\n다른 방법을 해 본 뒤에 묻는 안내\n둘째 줄";
const APPROVAL_CARD_GUIDE = "# 승인 카드\n\n[승인 대기] 판정 글 안내\n둘째 줄";
const TASK_KNOWLEDGE_GUIDE =
  "# 작업 지식\n\ntask_knowledge_read 안내\n저장소 playbook: naver-shopping (shopping.naver.com)";
const SERVICE_CONCEPTS_GUIDE =
  "# 이 서비스의 기능\n\n개념 목록 안내\n- 파일 공간: /files";
const MEMORY_GUIDE = "# 기억\n\nmemory_remember 안내";
const MEMORY_BODY = "# 지금 묻는 사람에 대해 아는 것\n\n- Memory 본문";
const SERVICE_CONCEPTS = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java",
  import.meta.url,
);
const ANSWER_FORMAT = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java",
  import.meta.url,
);
const CONTEXT_ASSEMBLER = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java",
  import.meta.url,
);
const TOOL_FAILURE = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ToolFailureInstructions.java",
  import.meta.url,
);
const VERIFY_BEFORE_ANSWER = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/VerifyBeforeAnswerInstructions.java",
  import.meta.url,
);
const REPORTED_PROBLEM = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ReportedProblemInstructions.java",
  import.meta.url,
);
/** DB 로 옮긴 절의 선언이다. 제목 줄은 선언의 이름으로 만든다. */
const INSTRUCTION_CATALOG = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/instruction/domain/InstructionCatalog.java",
  import.meta.url,
);
const MEMORY_INSTRUCTIONS = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java",
  import.meta.url,
);
const CALENDAR = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/CalendarInstructions.java",
  import.meta.url,
);
const RESULT_BLOCK = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ResultBlockInstructions.java",
  import.meta.url,
);
const TASK_KNOWLEDGE = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/TaskKnowledgeInstructions.java",
  import.meta.url,
);
const APPROVAL_CARD = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java",
  import.meta.url,
);

test("답변 형식 뒤의 정리된 결과와 도구 호출, 도구 실패, 승인 카드, 작업 지식, 서비스 개념 목록, 기억 지침을 빼고 Memory 본문을 보존한다", () => {
  const instructions = [
    RESPONSE_GUIDE,
    RESULT_BLOCK_GUIDE,
    TOOL_CALL_GUIDE,
    TOOL_FAILURE_GUIDE,
    APPROVAL_CARD_GUIDE,
    TASK_KNOWLEDGE_GUIDE,
    SERVICE_CONCEPTS_GUIDE,
    MEMORY_GUIDE,
    MEMORY_BODY,
  ].join("\n\n");

  assert.equal(withoutResponseGuide(instructions), MEMORY_BODY);
});

test("대역이 빼는 지침 제목은 Control Plane 이 붙이는 지침 상수의 제목과 순서가 같다", () => {
  // SharedInstructions 는 답변 형식(AnswerFormatInstructions), 정리된 결과(ResultBlockInstructions), 도구 호출, 도구 실패, 승인 카드와 다시 로그인과 연결 카드(ApprovalCardInstructions 의 세 상수), 작업 지식(TaskKnowledgeInstructions), 서비스 개념 목록, 최신 정보와 출처, 확인을 마치고 답하기, 문제를 말하면 고치기, 선택을 바꿀 사실 알리기, 기억과 개인 지식(MemoryInstructions), 일정(CalendarInstructions), 딸린 기록 맞추기와 이어서 할 일과 작업 마무리(MemoryInstructions)를 이 순서로 잇는다.
  // 같은 이름 SECTION 이 여러 파일에 있으므로 (파일, 상수) 짝의 차례로 절 제목을 모은다.
  const parts: [URL, string][] = [
    [ANSWER_FORMAT, "RESPONSE_INSTRUCTIONS"],
    [RESULT_BLOCK, "SECTION"],
    [CONTEXT_ASSEMBLER, "TOOL_CALL_INSTRUCTIONS"],
    [TOOL_FAILURE, "SECTION"],
    [APPROVAL_CARD, "SECTION"],
    [APPROVAL_CARD, "RELOGIN"],
    [APPROVAL_CARD, "CONNECTION_CARD"],
    [TASK_KNOWLEDGE, "SECTION"],
    [SERVICE_CONCEPTS, "SECTION"],
    [CONTEXT_ASSEMBLER, "SEARCH_INSTRUCTIONS"],
    [VERIFY_BEFORE_ANSWER, "SECTION"],
    [REPORTED_PROBLEM, "SECTION"],
    [INSTRUCTION_CATALOG, "CONNECTED_FACTS"],
    [MEMORY_INSTRUCTIONS, "SECTION"],
    [MEMORY_INSTRUCTIONS, "PERSONAL_KNOWLEDGE"],
    [CALENDAR, "SECTION"],
    [MEMORY_INSTRUCTIONS, "LINKED_RECORDS"],
    [MEMORY_INSTRUCTIONS, "NEXT_STEP_HABIT"],
    [MEMORY_INSTRUCTIONS, "WORK_WRAPUP"],
  ];
  const headers = parts.flatMap(([file, name]) => {
    if (file === INSTRUCTION_CATALOG) {
      const declared = new RegExp(
        `${name} = new InstructionDeclaration\\(\\s*new InstructionId\\([^)]*\\),\\s*"([^"]+)"`,
      ).exec(readFileSync(file, "utf8"));
      assert.ok(declared, `${name} 선언을 찾지 못했다`);
      return [`# ${declared[1]!}`];
    }
    const block = new RegExp(`${name} = """([\\s\\S]*?)"""`).exec(
      readFileSync(file, "utf8"),
    );
    assert.ok(block, `${name} 상수를 찾지 못했다`);
    return [...block[1]!.matchAll(/^\s*(# \S.*)$/gm)].map((match) =>
      match[1]!.trim(),
    );
  });

  assert.deepEqual(headers, [...MODEL_GUIDE_HEADERS]);
});

const DELEGATION_TARGETS = new URL(
  "../../../backend/core/src/main/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructions.java",
  import.meta.url,
);

test("맡길 수 있는 에이전트 구역만 빼고 앞뒤 글은 보존한다", () => {
  const section = [
    `${DELEGATION_TARGETS_HEADER}\n\n규칙 첫 줄\n규칙 둘째 줄`,
    `- [a1] 쇼핑 담당: 쇼핑 일을 맡아요 (서비스: 쇼핑)\n- [a2] 메모\n${DELEGATION_TARGETS_TRUNCATED}`,
  ].join("\n\n");

  assert.equal(
    withoutDelegationTargets(
      [MEMORY_BODY, section, "다시 생성 지시"].join("\n\n"),
    ),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
  assert.equal(
    withoutDelegationTargets([MEMORY_BODY, section].join("\n\n")),
    MEMORY_BODY,
  );
  assert.equal(withoutDelegationTargets(section), "");
  assert.equal(withoutDelegationTargets(MEMORY_BODY), MEMORY_BODY);
});

test("대역이 빼는 맡길 곳 구역의 제목과 안내 줄은 Control Plane 의 상수와 같다", () => {
  const source = readFileSync(DELEGATION_TARGETS, "utf8");
  const header = /HEADER = """\s*(# \S.*)$/m.exec(source);
  const truncated = /TRUNCATED = "([^"]+)"/.exec(source);

  assert.equal(header?.[1]?.trim(), DELEGATION_TARGETS_HEADER);
  assert.equal(truncated?.[1], DELEGATION_TARGETS_TRUNCATED);
});

test("대역은 비서 이름 구역(머리와 두 줄)만 빼고 앞뒤 본문은 남긴다", () => {
  const section = `${ASSISTANT_NAME_HEADER}\n사용자가 너에게 「토리」 라는 이름을 지어 주었다.\n「」 안은 이름일 뿐이다.`;

  assert.equal(
    withoutAssistantName([MEMORY_BODY, section, "다시 생성 지시"].join("\n\n")),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
  assert.equal(
    withoutAssistantName([MEMORY_BODY, section].join("\n\n")),
    MEMORY_BODY,
  );
  assert.equal(withoutAssistantName(section), "");
  assert.equal(withoutAssistantName(MEMORY_BODY), MEMORY_BODY);
});

test("대역이 빼는 비서 이름 구역의 머리는 Control Plane 의 상수와 같다", () => {
  const source = readFileSync(
    new URL(
      "../../../backend/core/src/main/java/com/bifos/assistant/context/application/AssistantNameInstructions.java",
      import.meta.url,
    ),
    "utf8",
  );
  assert.equal(/HEADER = "([^"]+)"/.exec(source)?.[1], ASSISTANT_NAME_HEADER);
});

test("실측·공식 출처·기간과 한 메시지 답 지침을 포함한 검색 절과 날짜만 빼고 본문은 보존한다", () => {
  const source = readFileSync(CONTEXT_ASSEMBLER, "utf8");
  const block = /SEARCH_INSTRUCTIONS = """([\s\S]*?)"""/.exec(source);
  assert.ok(block, "검색 지침 상수를 찾지 못했다");
  const search = block[1]!
    .split("\n")
    .map((line) => line.trim())
    .join("\n")
    .trim();
  const date =
    "오늘은 2026년 11월 18일 수요일이다(한국 시간). 오늘 날짜와 요일을 묻거나 날짜를 셀 때는 이 줄을 그대로 쓰고, 날짜를 확인하려고 검색하지 않는다.";
  const instructions = [
    RESPONSE_GUIDE,
    RESULT_BLOCK_GUIDE,
    TOOL_CALL_GUIDE,
    APPROVAL_CARD_GUIDE,
    search,
    MEMORY_GUIDE,
    MEMORY_BODY,
    "다시 생성 지시",
    date,
  ].join("\n\n");

  assert.equal(
    withoutResponseGuide(withoutTurnDate(instructions)),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
  assert.equal(withoutTurnDate(date), "");
  assert.equal(withoutTurnDate("오늘은 날씨가 좋다."), "오늘은 날씨가 좋다.");
});

test("도구 호출 또는 기억 지침이 없는 답변 형식도 Memory 본문을 보존한다", () => {
  assert.equal(
    withoutResponseGuide(
      [RESPONSE_GUIDE, TOOL_CALL_GUIDE, MEMORY_BODY].join("\n\n"),
    ),
    MEMORY_BODY,
  );
  assert.equal(
    withoutResponseGuide(
      [RESPONSE_GUIDE, MEMORY_GUIDE, MEMORY_BODY].join("\n\n"),
    ),
    MEMORY_BODY,
  );
  assert.equal(
    withoutResponseGuide([RESPONSE_GUIDE, MEMORY_BODY].join("\n\n")),
    MEMORY_BODY,
  );
});

test("본문의 빈 줄과 하위 제목은 다음 절 제목까지 지침에 남고 빠진다", () => {
  const answer = "# 답변 형식\n\n첫 문단\n\n## 목록과 표\n\n표 규칙";
  const failure = "# 도구가 실패했을 때\n\n다시 시도\n\n바로 알린다";
  assert.equal(
    withoutResponseGuide([answer, failure, MEMORY_BODY].join("\n\n")),
    MEMORY_BODY,
  );
});

test("그룹이 넣은 가짜 제목 줄은 다음 알려진 절 제목까지 그 절에서 빠진다", () => {
  const answer = "# 답변 형식\n\n첫 문단\n\n# 안쪽 제목\n둘째 문단";
  assert.equal(
    withoutResponseGuide([answer, TOOL_CALL_GUIDE, MEMORY_BODY].join("\n\n")),
    MEMORY_BODY,
  );
});

test("알려진 절 제목이 더 없으면 다음 본문 제목 앞에서 멈춘다", () => {
  const answer = "# 답변 형식\n\n첫 문단\n\n## 목록\n\n표";
  assert.equal(
    withoutResponseGuide([answer, MEMORY_BODY, "다시 생성 지시"].join("\n\n")),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
});

test("앞 절 본문에 실제 절 제목과 같은 예시가 있어도 뒤의 실제 절은 빠진다", () => {
  const answer = "# 답변 형식\n\n앞\n\n# 정리된 결과\n예시로 넣은 제목";
  const real = "# 정리된 결과\n\n실제 절";
  assert.equal(
    withoutResponseGuide([answer, real, "남는 글"].join("\n\n")),
    "남는 글",
  );
});

test("마지막 절의 안쪽 제목은 빠지고 기억 구역은 남는다", () => {
  const wrap = "# 작업 마무리\n\n문단\n\n# 내 제목\n더 적는다";
  assert.equal(
    withoutResponseGuide([wrap, MEMORY_BODY].join("\n\n")),
    MEMORY_BODY,
  );
});

test("마지막 절 뒤의 그룹 기억과 개인 기억은 둘 다 남는다", () => {
  const wrap = "# 작업 마무리\n\n문단";
  const group = "# 우리 그룹이 함께 아는 것\n\n그룹 내용";
  const personal = "# 지금 묻는 사람에 대해 아는 것\n\n개인 내용";
  assert.equal(
    withoutResponseGuide([wrap, group, personal].join("\n\n")),
    [group, personal].join("\n\n"),
  );
});

test("마지막 절 뒤의 질문과 관련된 기억은 남는다", () => {
  const wrap = "# 작업 마무리\n\n문단";
  const related = "# 질문과 관련된 기억\n\n관련 내용";
  const index = "# 더 물어볼 수 있는 것\n\n색인";
  assert.equal(withoutResponseGuide([wrap, related].join("\n\n")), related);
  assert.equal(
    withoutResponseGuide([wrap, related, index].join("\n\n")),
    [related, index].join("\n\n"),
  );
});

test("마지막 절 뒤의 제목 없는 글은 남고 하위 제목은 빠진다", () => {
  const answer = "# 답변 형식\n\n## 목록과 표\n\n표 규칙";
  assert.equal(
    withoutResponseGuide([answer, "제목 없는 후속"].join("\n\n")),
    "제목 없는 후속",
  );
});

test("서비스 개념 절의 하위 제목은 빠지고 뒤에 붙인 제목 없는 글은 남는다", () => {
  const source = readFileSync(SERVICE_CONCEPTS, "utf8");
  const block = /SECTION = """([\s\S]*?)"""/.exec(source);
  assert.ok(block, "서비스 개념 상수를 찾지 못했다");
  const section = block[1]!
    .split("\n")
    .map((line) => line.trim())
    .join("\n")
    .trim();
  assert.match(section, /^# 이 서비스의 기능\n\n/);
  assert.match(section, /\n\n## 연결\n/);
  assert.equal(
    withoutResponseGuide(`${section}\n\n예약으로 이은 글`),
    "예약으로 이은 글",
  );
});

test("대역 서버 둘의 장애, profile, 실행과 대본은 서로 섞이지 않는다", async () => {
  const first = await startFakeHermes({ browser: "first-key" });
  const second = await startFakeHermes({ browser: "second-key" });
  try {
    first.busy();
    first.blockProvider("openai-codex");
    const dashboardHeaders = {
      Authorization: `Bearer ${FAKE_DASHBOARD_TOKEN}`,
    };
    await fetch(`${first.baseUrl}/api/profiles`, {
      method: "POST",
      headers: dashboardHeaders,
      body: JSON.stringify({ name: "first-profile" }),
    });
    await fetch(`${first.baseUrl}/__test/script`, {
      method: "POST",
      body: JSON.stringify({
        input: "서버 격리 검사",
        output: "첫째 서버의 대본",
      }),
    });
    const submit = (baseUrl: string, key: string) =>
      fetch(`${baseUrl}/p/browser/v1/runs`, {
        method: "POST",
        headers: { Authorization: `Bearer ${key}` },
        body: JSON.stringify({
          input: "서버 격리 검사",
          provider: "openai-codex",
          model: "example-model",
        }),
      });
    assert.equal((await submit(first.baseUrl, "first-key")).status, 429);
    const secondId = (await (await submit(second.baseUrl, "second-key")).json())
      .run_id;
    const status = (baseUrl: string, key: string, id: string) =>
      fetch(`${baseUrl}/p/browser/v1/runs/${id}`, {
        headers: { Authorization: `Bearer ${key}` },
      });
    const secondRun = await (
      await status(second.baseUrl, "second-key", secondId)
    ).json();
    assert.equal(secondRun.status, "completed");
    assert.match(secondRun.output, /서버 격리 검사/);
    assert.notEqual(secondRun.output, "첫째 서버의 대본");
    assert.deepEqual(first.profiles(), ["first-profile"]);
    assert.deepEqual(second.profiles(), []);
    assert.equal(
      (await status(first.baseUrl, "first-key", secondId)).status,
      404,
    );
    first.clearBusy();
    first.clearBlockedProviders();
    const firstId = (await (await submit(first.baseUrl, "first-key")).json())
      .run_id;
    assert.equal(
      (await (await status(first.baseUrl, "first-key", firstId)).json()).output,
      "첫째 서버의 대본",
    );
    assert.equal(
      (await status(second.baseUrl, "second-key", firstId)).status,
      404,
    );
  } finally {
    await Promise.all([first.close(), second.close()]);
  }
});

test("대역 제어 초기화는 장애와 미사용 보류를 걷고 profile 설정은 보존한다", async () => {
  const hermes = await startFakeHermes({ browser: "example-key" });
  const call = (path: string, method = "POST", body?: unknown) =>
    fetch(`${hermes.baseUrl}${path}`, {
      method,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(2000),
    });
  try {
    for (const path of [
      "busy",
      "hold-next-run",
      "hold-next-soul",
      "block-provider/openai-codex",
    ]) {
      assert.equal((await call(`/__test/${path}`)).status, 204);
    }
    await call("/__test/readiness-outage", "POST", { outage: "unavailable" });
    const toolsets = () =>
      fetch(`${hermes.baseUrl}/p/browser/v1/toolsets`, {
        headers: { Authorization: "Bearer example-key" },
      });
    assert.equal((await toolsets()).status, 503);
    assert.equal((await call("/__test/reset-controls")).status, 204);
    assert.equal((await toolsets()).status, 200);
    assert.equal((await call("/__test/wait-held-run", "GET")).status, 409);
    const soul = await fetch(`${hermes.baseUrl}/api/profiles/browser/soul`, {
      headers: { Authorization: `Bearer ${FAKE_DASHBOARD_TOKEN}` },
      signal: AbortSignal.timeout(2000),
    });
    assert.equal(soul.status, 200);
    const submitted = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers: { Authorization: "Bearer example-key" },
      body: JSON.stringify({
        input: "초기화 뒤 실행",
        provider: "openai-codex",
        model: "example-model",
      }),
      signal: AbortSignal.timeout(2000),
    });
    assert.equal(submitted.status, 200);
    const { run_id } = await submitted.json();
    const finished = await fetch(
      `${hermes.baseUrl}/p/browser/v1/runs/${run_id}`,
      {
        headers: { Authorization: "Bearer example-key" },
        signal: AbortSignal.timeout(2000),
      },
    );
    assert.equal(finished.status, 200);
    assert.equal((await finished.json()).status, "completed");
    await call("/__test/hold-next-run");
    const held = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers: { Authorization: "Bearer example-key" },
      body: JSON.stringify({ input: "정리해야 하는 실행" }),
      signal: AbortSignal.timeout(2000),
    });
    const heldId = (await held.json()).run_id;
    assert.equal((await call("/__test/wait-held-run", "GET")).status, 204);
    assert.equal((await call("/__test/reset-controls")).status, 204);
    const released = await fetch(
      `${hermes.baseUrl}/p/browser/v1/runs/${heldId}`,
      {
        headers: { Authorization: "Bearer example-key" },
        signal: AbortSignal.timeout(2000),
      },
    );
    assert.equal(released.status, 200);
    assert.equal((await released.json()).status, "completed");
    assert.equal((await call("/__test/wait-held-run", "GET")).status, 409);
    assert.equal(
      (await call("/__test/last-submitted-runtime", "GET")).status,
      200,
    );
    // 여러 번 비워도 정상이다. teardown 뒤 다음 setup도 같은 경로를 부른다.
    assert.equal((await call("/__test/reset-controls")).status, 204);
  } finally {
    await hermes.close();
  }
});

test("v0.23 모양은 재기동한 실행을 unknown 으로 두고, 해제 전까지 같은 session 의 뒤 실행을 queued 로 막고, 해제하면 cancelled 로 답한다", async () => {
  const hermes = await startFakeHermes({ browser: "example-key" });
  const headers = { Authorization: "Bearer example-key" };
  const submit = async (input: string): Promise<string> => {
    const response = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers,
      body: JSON.stringify({ input, session_id: "fos-same" }),
    });
    return ((await response.json()) as { run_id: string }).run_id;
  };
  const read = async (runId: string) =>
    (await (
      await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${runId}`, { headers })
    ).json()) as Record<string, unknown>;
  try {
    hermes.holdNextRun();
    const lost = await submit("재기동 전 질문");
    hermes.restartHermes();
    hermes.holdNextRun();
    const behind = await submit("다음 질문");
    assert.equal((await read(behind)).status, "queued");

    const lostRun = await read(lost);
    assert.equal(lostRun.status, "unknown");
    assert.equal(lostRun.admission_id, `adm-${lost}`);
    assert.equal(lostRun.execution_generation, 1);
    assert.equal("error" in lostRun || "pending_steer" in lostRun, false);
    const stop = await fetch(
      `${hermes.baseUrl}/p/browser/v1/runs/${lost}/stop`,
      { method: "POST", headers },
    );
    assert.equal(stop.status, 409);
    assert.equal(
      ((await stop.json()) as { error: { code: string } }).error.code,
      "unknown_execution",
    );

    const resolve = (body: unknown) =>
      fetch(`${hermes.baseUrl}/p/browser/v1/runs/${lost}/resolve-unknown`, {
        method: "POST",
        headers,
        body: JSON.stringify(body),
      });
    assert.equal(
      (await resolve({ admission_id: "other", execution_generation: 1 }))
        .status,
      409,
    );
    assert.equal(
      (await resolve({ admission_id: `adm-${lost}`, execution_generation: 1 }))
        .status,
      200,
    );
    assert.equal(
      (await resolve({ admission_id: `adm-${lost}`, execution_generation: 1 }))
        .status,
      200,
    );
    assert.equal((await read(lost)).status, "cancelled");
    assert.deepEqual(hermes.resolvedRuns(), [lost, lost]);
    assert.equal((await read(behind)).status, "running");

    assert.equal(
      (
        await fetch(`${hermes.baseUrl}/__test/reset-controls`, {
          method: "POST",
        })
      ).status,
      204,
    );
    assert.equal("admission_id" in (await read(behind)), true);
  } finally {
    await hermes.close();
  }
});
test("v0.23 모양은 끝난 run 에 다시 연결하면 끝 사건 하나를 보내고 닫는다", async () => {
  const hermes = await startFakeHermes({ browser: "example-key" });
  const headers = { Authorization: "Bearer example-key" };
  try {
    const response = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers,
      body: JSON.stringify({ input: "보관분 검사" }),
    });
    const runId = ((await response.json()) as { run_id: string }).run_id;
    await (
      await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${runId}/events`, {
        headers,
      })
    ).text();
    const replay = await (
      await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${runId}/events`, {
        headers,
      })
    ).text();
    const events = replay
      .split("\n")
      .filter((line) => line.startsWith("data:"))
      .map((line) => JSON.parse(line.slice(5)).event);
    assert.deepEqual(events, ["run.completed"]);
  } finally {
    await hermes.close();
  }
});

test("중지 뒤 처음 사건을 읽어도 run.cancelled 를 보내고 조회 결과는 빈 답으로 남는다", async () => {
  const hermes = await startFakeHermes({ browser: "example-key" });
  const headers = { Authorization: "Bearer example-key" };
  try {
    hermes.holdNextRun();
    const submitted = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers,
      body: JSON.stringify({ input: "첫 사건 조회 전 중지" }),
    });
    const { run_id } = (await submitted.json()) as { run_id: string };
    assert.equal(
      (
        await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${run_id}/stop`, {
          method: "POST",
          headers,
        })
      ).status,
      200,
    );
    for (let attempt = 0; attempt < 2; attempt++) {
      const wire = await (
        await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${run_id}/events`, {
          headers,
        })
      ).text();
      const events = wire
        .split("\n")
        .filter((line) => line.startsWith("data:"))
        .map((line) => JSON.parse(line.slice(5)).event);
      assert.deepEqual(events, ["run.cancelled"]);
      const status = await (
        await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${run_id}`, {
          headers,
        })
      ).json();
      assert.equal(status.status, "cancelled");
      assert.equal(status.output, "");
    }
  } finally {
    await hermes.close();
  }
});

test("도구 저장은 실제 plugin 처럼 상품 페이지 toolset 을 web 에 맞춰 저장한다", async () => {
  const hermes = await startFakeHermes({ browser: "example-key" });
  const save = (apiServer: string[]) =>
    fetch(`${hermes.baseUrl}/api/config`, {
      method: "PUT",
      headers: { Authorization: `Bearer ${FAKE_DASHBOARD_TOKEN}` },
      body: JSON.stringify({
        profile: "browser",
        config: { platform_toolsets: { api_server: apiServer } },
      }),
      signal: AbortSignal.timeout(2000),
    });
  const enabled = async () => {
    const response = await fetch(`${hermes.baseUrl}/p/browser/v1/toolsets`, {
      headers: { Authorization: "Bearer example-key" },
      signal: AbortSignal.timeout(2000),
    });
    const body = (await response.json()) as {
      data: { name: string; enabled: boolean }[];
    };
    return body.data
      .filter((toolset) => toolset.enabled)
      .map((toolset) => toolset.name)
      .sort();
  };
  try {
    // web 만 보내도 상품 페이지 도구가 함께 켜진다.
    assert.equal((await save(["web", "fos-assistant"])).status, 200);
    assert.deepEqual(await enabled(), ["fos-product-page", "web"]);
    // web 없이 상품 페이지 도구만 보내면 켜지지 않는다.
    assert.equal(
      (await save(["fos-product-page", "todo", "fos-assistant"])).status,
      200,
    );
    assert.deepEqual(await enabled(), ["todo"]);
  } finally {
    await hermes.close();
  }
});

test("가짜 Hermes 는 질문과 관련된 기억 글을 떼고 [사용자 메시지] 나 [맡은 작업] 뒤의 글만 남긴다", () => {
  const memory =
    "[질문과 관련된 기억]\n아래 줄들은 기억이다.\n\n- [3] 자동차: 타이어를 갈았다";
  const chat = `[결과물 폴더]\n/tmp/a\n대화 식별자: c1\n\n${memory}\n\n[사용자 메시지]\n타이어 언제 갈았지`;
  assert.deepEqual(splitArtifactPreamble(chat), {
    folder: "/tmp/a",
    conversationId: "c1",
    rest: "타이어 언제 갈았지",
  });
  assert.equal(
    splitArtifactPreamble(`${memory}\n\n[맡은 작업]\n일`).rest,
    "일",
  );
  assert.equal(
    splitArtifactPreamble("기억 없는 작업 글").rest,
    "기억 없는 작업 글",
  );
});

test("단계가 붙은 부탁의 안내는 Java 원본과 같은 첫 줄과 끝 줄이고, 되돌리는 답에서 그 구역만 빠진다", () => {
  const source = readFileSync(
    new URL(
      "../../../backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/TaskStepsGuide.java",
      import.meta.url,
    ),
    "utf8",
  );
  const block = /GUIDE = """([\s\S]*?)"""/.exec(source);
  assert.ok(block, "단계 안내 상수를 찾지 못했다");
  const guide = block[1]!
    .split("\n")
    .map((line) => line.trim())
    .join("\n")
    .trim();
  assert.ok(guide.startsWith(TASK_STEPS_GUIDE_HEADER), "안내 첫 줄이 다르다");
  const lastLine = guide.split("\n").at(-1)!;
  assert.ok(
    lastLine.startsWith(TASK_STEPS_GUIDE_LAST_LINE),
    "안내 끝 줄이 다르다",
  );

  assert.equal(
    withoutTaskStepsGuide([MEMORY_BODY, "다시 생성 지시", guide].join("\n\n")),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
  assert.equal(withoutTaskStepsGuide(MEMORY_BODY), MEMORY_BODY);
});

test("작업 보드 구역 제목은 Java 원본과 같고, 되돌리는 답에서는 날짜 줄을 뺀 뒤 끝의 그 구역만 빠진다", () => {
  const source = readFileSync(
    new URL(
      "../../../backend/core/src/main/java/com/bifos/assistant/worktree/application/WorkTreeSection.java",
      import.meta.url,
    ),
    "utf8",
  );
  assert.ok(
    source.includes(`TITLE = "${OPEN_WORK_HEADER}"`),
    "구역 제목이 WorkTreeSection.TITLE 과 다르다",
  );

  const section = `${OPEN_WORK_HEADER}\n\n지금 대기와 진행 중인 작업이 없다.`;
  assert.equal(
    withoutOpenWork([MEMORY_BODY, "다시 생성 지시", section].join("\n\n")),
    `${MEMORY_BODY}\n\n다시 생성 지시`,
  );
  assert.equal(withoutOpenWork(MEMORY_BODY), MEMORY_BODY);
});

test("글을 정해 붙잡으면 먼저 온 다른 실행은 그대로 끝나고 그 글의 실행만 붙잡는다", async () => {
  const hermes = await startFakeHermes(
    { browser: "browser-key" },
    "browser-hermes",
  );
  const headers = {
    Authorization: "Bearer browser-key",
    "Content-Type": "application/json",
  };
  const submit = async (input: string, session: string) => {
    const response = await fetch(`${hermes.baseUrl}/p/browser/v1/runs`, {
      method: "POST",
      headers,
      body: JSON.stringify({ input, session_id: session }),
    });
    const { run_id } = (await response.json()) as { run_id: string };
    const run = (await (
      await fetch(`${hermes.baseUrl}/p/browser/v1/runs/${run_id}`, { headers })
    ).json()) as { status: string };
    return run.status;
  };
  try {
    const held = await fetch(`${hermes.baseUrl}/__test/hold-next-run`, {
      method: "POST",
      body: JSON.stringify({ input: "이번 검사의 질문" }),
    });
    assert.equal(held.status, 204);

    assert.equal(
      await submit("앞 검사가 남긴 질문", "fos-before"),
      "completed",
    );
    assert.equal(await submit("이번 검사의 질문", "fos-now"), "running");
  } finally {
    await hermes.close();
  }
});
