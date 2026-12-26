import { join } from "node:path";
import {
  mkdirSync,
  writeFileSync,
  existsSync,
  readdirSync,
  readFileSync,
} from "node:fs";

/** Control Plane 이 스킬 커맨드를 바꿔 보낸 입력에 든 `skill_view` 호출이다. 이름 규칙은 올린 스킬과 같다. */
export const SKILL_VIEW_CALL = /skill_view\(name="([a-z0-9][a-z0-9-]{0,63})"\)/;

/**
 * Hermes 가 스스로 가진 스킬이다. 올린 스킬과 이름이 같으면 올린 것이 가려지므로 Control Plane 이 같은
 * 이름을 거절해야 한다. 목록의 `HERMES` 출처도 이것으로 본다.
 */
export const BUILTIN_SKILLS = [
  { name: "hermes-help", description: "Hermes 사용법을 안내한다" },
  // Hermes 이름 규칙은 올린 스킬 규칙과 달리 점과 밑줄을 받는다. 켜고 끄기 검사가 이 이름을 쓴다.
  { name: "note_taking.v2", description: "메모를 정리한다" },
] as const;

/** 도구 가리기 검사만 쓰는 가짜 값이다. 실제 연결 값이 아니다. */
export const TOOL_DETAIL_SECRETS = [
  "12345678-1234-5678-9012-123456789abc",
  "short-test-secret",
  "ghp_redactionexample",
] as const;

export const TOOL_DETAIL_SAMPLE = JSON.stringify({
  id: TOOL_DETAIL_SECRETS[0],
  token: TOOL_DETAIL_SECRETS[1],
  note: TOOL_DETAIL_SECRETS[2],
  price: 12000,
});

/** 이 글을 입력으로 보내면 세션 조회가 실행에 실어 보낸 것과 다른 모델을 답한다. */
export const SESSION_MODEL_PROBE = "세션 모델 검사";

/**
 * 그 실행이 실제로 쓴 모델을 정한다. 세션 행만 이 값을 갖는다.
 *
 * <p>가격을 검사하는 화면 검사들이 입력으로 모델을 고른다. 요청에 실어 보낸 모델과 다르게 답해야 실제로
 * 돈 모델을 읽고 있는지 알 수 있다.
 */
export function actualModelFor(input: string, requested: string): string {
  if (input === SESSION_MODEL_PROBE) return "example-provider/example-model-c";
  if (input === "가격 없음 검사") return "unknown-model";
  if (input === "무료 모델 검사") return "gpt-zero";
  return requested;
}

/**
 * Control Plane 이 모든 대화 실행에 붙이는 묻는 형식 안내의 첫 줄이다. `AskFormat.GUIDE` 와 같아야 한다.
 *
 * <p>대역은 받은 instructions 를 답에 되돌려 준다. 안내에는 `<ask>` 예시가 있어서 그대로 두면 모든 답에 카드가 그려진다.
 * 그래서 되돌릴 때 그 구역만 뺀다. 안내가 붙었는지는 `lastSubmittedInstructions()` 로 따로 본다.
 */
export const ASK_GUIDE_HEADER = "# 사용자에게 물을 때";

/** 안내의 마지막 줄 앞머리다. 안내 구역이 어디서 끝나는지 이것으로 안다. */
export const ASK_GUIDE_LAST_LINE = "- 왜 묻는지는";

/**
 * 사람이 보낸 대화 turn 의 지시 끝(오늘 날짜 줄 앞)에 붙는 단계가 붙은 부탁의 안내 첫 줄이다. `TaskStepsGuide.GUIDE` 와 같아야 한다.
 * 되돌리는 답에 섞이지 않게 뺀다. 안내가 붙었는지는 `lastSubmittedInstructions()` 로 따로 본다.
 */
export const TASK_STEPS_GUIDE_HEADER = "# 단계가 붙은 부탁";

/** 단계 안내의 마지막 줄 앞머리다. */
export const TASK_STEPS_GUIDE_LAST_LINE = "- 글에 출처";

/** 이 글을 보내면 결과물 폴더에 HTML 과 그것이 부르는 사진을 쓰고 답한다. */
export const ARTIFACT_PROBE = "결과물 파일 검사";

/** 이 글을 보내면 폴더 이름이 같은 `초안/index.html` 을 두 상위 폴더에 하나씩 쓰고 답한다. */
export const ARTIFACT_SAME_NAME_PROBE = "같은 이름 결과물 파일 검사";

/** 실제 MCP 호출로 HTML과 CSS를 저장하는지 보는 입력이다. */
export const ARTIFACT_WRITE_PROBE = "MCP 결과물 파일 검사";

/** 이 글을 보내면 profile 플러그인처럼 만든 그림 한 장을 Control Plane 에 올리고, Hermes 쪽 경로가 든 답을 한다. */
export const IMAGE_GENERATE_PROBE = "수채화 고양이 그려 줘";

/** 그림 검사에서 대역이 올리는 제목과 자세한 지시문이다. 지시문은 사용자의 부탁 글과 다르고 더 길다. */
export const IMAGE_GENERATE_TITLE = "수채화 고양이";
export const IMAGE_GENERATE_PROMPT =
  "창가에 앉아 밖을 보는 회색 줄무늬 고양이. 수채화, 번지는 붓 자국, 부드러운 오후 햇살이 왼쪽에서 들어온다. 배경은 흐린 연두색 정원이고 글자는 넣지 않는다.";

/** 그림 검사의 답이다. 실제 모델이 hook 없이 적는 Hermes 쪽 경로를 흉내 낸다. Control Plane 은 내보낼 때 이 경로를 뺀다. */
export const IMAGE_GENERATE_ANSWER =
  "수채화 고양이를 만들었다.\n\nMEDIA:/srv/fake-hermes/profiles/dad/cache/generated/images/openai_codex_medium_1.png";

/**
 * 이 글 뒤에 공백과 Memory 번호를 붙여 보내면 그 run 안에서 `memory_read` 를 부르고, 도구 결과의 text 를 답으로 돌려준다.
 */
export const MEMORY_READ_PROBE = "MCP Memory 읽기 검사";

/** 이 글과 빈칸 뒤의 JSON 을 `follow_up_propose` 의 인자로 실어 부르고, 도구 결과의 text 를 답으로 돌려준다. */
export const FOLLOW_UP_PROPOSE_PROBE = "MCP 할 일 제안 검사";

/**
 * 이 글로 시작하는 입력을 받으면 그 run 안에서 하위 에이전트 session 을 등록하고, 답으로 자식 session 을 돌려준다.
 *
 * <p>실제 플러그인의 `subagent_start` hook 처럼 부모 run 이 끝나기 전에 등록을 마친다. 자식의 도구 호출은 시나리오가
 * 부모가 끝난 뒤 `readMemoryAsSubagent` 로 부른다.
 */
export const SUBAGENT_MEMORY_PROBE = "MCP 하위 에이전트 검사";

/**
 * 기존 자식 검사와 같은 흐름이되, 자식 session 응답에 부모 바인딩과 다른 provider 와 모델을 싣는 입력이다.
 * 자식 금액이 부모의 가격이 아니라 자식의 provider 와 모델로 계산되는지 본다.
 */
export const SUBAGENT_PROVIDER_PROBE = "자식 provider 확인 검사";

/**
 * 이 글로 시작하는 입력을 받으면 그 뒤의 줄마다 `<등록 이름> <JSON 인자>` 를 읽어, profile 플러그인의 hook 처럼
 * 차례로 Control Plane 에 판정을 묻는다. 답은 줄마다 `<등록 이름>: allow` 나 `<등록 이름>: block <글>` 이다.
 * `allow` 인 호출만 플러그인 서버에 닿은 것으로 치고 `connectorToolCalls` 에 남긴다.
 */
export const CONNECTOR_TOOL_PROBE = "플러그인 도구 검사";

/** 성공으로 끝나지만 답 글이 공백뿐인 실행이다. Control Plane 이 같은 세션에 한 번 다시 묻는다(answer-quality 스펙 REQ21). */
export const EMPTY_ANSWER_PROBE = "빈 답 다시 묻기 검사";

/** 다시 물어도 답이 공백뿐인 실행이다. 다시 묻는 run 도 빈 답으로 끝난다. */
export const EMPTY_ANSWER_TWICE_PROBE = "빈 답 두 번 검사";

/** Control Plane 이 다시 묻는 글의 앞머리다. `ChatRunEvents.ASK_AGAIN_INPUT` 과 맞춘다. */
export const ASK_AGAIN_MARK = "방금 한 일을 사용자에게 답해 줘.";

/** 이 글을 보내면 도구를 부르지 않고 답만 한다. 사건 스트림에는 답 조각과 끝 사건만 온다. */
export const NO_TOOL_CALL_PROBE = "도구 없는 실행 검사";

/**
 * steer 를 받는 실행이다. 도구를 하나 부른 뒤 끼운 글을 기다리고, 받으면 `run.steered` 를 내고 그 글을 모델에 넣은 것으로
 * 슬롯을 비운 뒤 도구를 하나 더 부른다. 붙잡아 두면 풀 때까지 `running` 이다.
 *
 * <p>설정을 켠 E2E 와 브라우저 검사에서 지금 대기열 검사가 흔들리지 않게, 이 두 입력으로 연 실행만 steer 를 받는다.
 * 실제 Hermes 는 도는 실행이면 모두 받는다.
 */
export const STEER_PROBE = "끼우기 검사";

/** 도구 없이 답만 쓰는 실행이다. 끼운 글을 모델에 넣지 못하고, 끝날 때 `pending_steer` 로 돌려준다. */
export const STEER_UNREAD_PROBE = "끼우기 못 넣음 검사";

/** 이 입력으로 연 실행만 steer 를 받는다. */
export function acceptsSteer(input: string): boolean {
  return input === STEER_PROBE || input === STEER_UNREAD_PROBE;
}

/**
 * 판정 profile 실행의 답이다. 판단 입력의 마지막 「## 새 글」 끝에 붙은 검사 표식으로 정한다(답 중 글 판단 설계 「검증 전략」).
 * 표식이 없으면 새 요청(`new`)이다. `[[judge:fail]]` 이면 판단 실행이 실패한다(undefined).
 */
export function judgeVerdictFor(input: string): string | undefined {
  const at = input.lastIndexOf("## 새 글");
  const text = (at < 0 ? input : input.slice(at)).trimEnd();
  const verdict = (intent: string, stop: object | null, followUp: boolean) =>
    JSON.stringify({ intent, ambiguous: false, stop, followUp });
  if (text.endsWith("[[judge:fail]]")) return undefined;
  if (text.endsWith("[[judge:steer]]")) return verdict("steer", null, false);
  if (text.endsWith("[[judge:stop+]]"))
    return verdict("stop", { target: "answer" }, true);
  if (text.endsWith("[[judge:stop]]"))
    return verdict("stop", { target: "answer" }, false);
  return verdict("new", null, false);
}

/**
 * 허용된 플러그인 도구 호출의 완료 사건이 싣는 결과 미리보기다. 외부 서비스가 돌려준 글을 뜻하는 가짜 값이고, 실행 기록과 화면에는
 * 어디에도 남지 않아야 한다.
 */
export const CONNECTOR_RESULT_SAMPLE = "외부-결과-4821";

/** 허용된 플러그인 도구 호출의 `query` 인자로 보내 시작 사건의 미리보기에 실리는 가짜 값이다. 실행 기록과 화면에는 남지 않아야 한다. */
export const CONNECTOR_ARGUMENT_SAMPLE = "외부-인자-4821";

/**
 * 이 글을 보내면 `terminal` 도구 사건을 많이 보내고, 도구 줄 하나를 시작만 한 채 `releaseLongActivity` 를
 * 기다린다. 첫 번째로 풀리면 그 줄을 끝내고 열 쌍과 시작만 한 줄 하나를 더 보내 다시 기다린다. 두 번째로 풀리면 그 줄을
 * 끝내고 열 쌍을 더 보낸 뒤 스트림을 닫는다. 펼친 작업 과정 목록의 높이와 스크롤, 맨 아래를 따라가는 동작을 보려는 입력이다.
 */
export const LONG_ACTIVITY_PROBE = "긴 작업 과정 검사";

/**
 * Control Plane 이 먼저 살펴보기 입력의 첫 줄로 넣는 글이다. 입력에 이것이 있으면 살펴보기 실행으로 본다.
 *
 * <p>`WakeCheck.OPENING` 과 같아야 한다. 어긋나면 살펴보기 실행이 보통 실행으로 답을 받아 결과 블록이 없다.
 */
export const PROACTIVE_CHECK_CALL =
  "먼저 살펴보기를 시작한다. 아래 맥락을 보고 이번에 살펴볼 것을 골라 Control Plane 지시대로 살펴본다.";

/** 각본 없는 살펴보기가 내는 발견 하나의 주제 키와 원문 주소다. */
export const PROACTIVE_DEFAULT_FINDING = {
  topicKey: "study:e2e-sample",
  title: "검사용 공부 자료",
  sourceUrl: "https://example.com/e2e/study",
} as const;

/** 결과 블록 JSON 을 답 끝에 둔 답 글을 만든다. 블록 앞의 글은 Control Plane 이 버린다. */
export function proactiveOutput(block: Record<string, unknown>): string {
  return `살펴본 결과를 정리했다.\n\n<fos-check-result>\n${JSON.stringify(block, null, 2)}\n</fos-check-result>`;
}

/**
 * 각본 없는 살펴보기의 답이다. 모델이 새로 알릴 발견 하나를 고른 것과 같다.
 */
export function defaultProactiveOutput(): string {
  return proactiveOutput({
    version: 1,
    outcome: "FINDINGS",
    summary: "공부 자료 하나를 찾았어요",
    findings: [
      {
        area: "study",
        topicKey: PROACTIVE_DEFAULT_FINDING.topicKey,
        title: PROACTIVE_DEFAULT_FINDING.title,
        sourceUrl: PROACTIVE_DEFAULT_FINDING.sourceUrl,
        checkedAt: new Date().toISOString(),
        whyItMatters: "검사에서만 쓰는 합성 발견이에요",
        facts: ["검사용 원문에 적힌 합성 사실"],
        next: { type: "QUESTION", text: "이 자료를 이번 주에 읽어 볼까요" },
      },
    ],
  });
}

/** 각본 없는 살펴보기가 흘리는 도구 사건이다. */
export const DEFAULT_PROACTIVE_TOOLS = ["web_search", "web_extract"];

/** 묻는 카드를 그리는지 보는 검사가 보내는 글이다. 이 글에는 답 끝에 `<ask>` 를 둔 답을 준다. */
export const ASK_CARD_PROBE = "묻는 카드 검사";

/** 질문 하나, 하나 고르기, 모든 선택지에 이모지가 있어 이모지 타일 빠른 답 카드가 되는 답을 받는 글이다. 둘째 선택지가 추천이다. */
export const ASK_QUICK_PROBE = "빠른 답 카드 검사";

/** 여러 개 고르기 질문 하나, 이모지 일부라 알약 칩 카드가 되는 답을 받는 글이다. */
export const ASK_CHIPS_PROBE = "여러 개 고르기 카드 검사";

/** 하나 고르기 질문 하나에 설명 있는 선택지가 있어 목록 행 빠른 답 카드가 되는 답을 받는 글이다. */
export const ASK_ROWS_PROBE = "설명 카드 검사";

/** 설명이 있는 여러 개 고르기 질문 하나라 줄 끝 체크 표시가 있는 목록 행 카드가 되는 답을 받는 글이다. */
export const ASK_ROWS_MULTI_PROBE = "설명 여러 개 고르기 카드 검사";

const ASK_PROBE_OUTPUTS: Record<string, string[]> = {
  [ASK_ROWS_MULTI_PROBE]: [
    "챙길 것을 골라 줘.",
    "",
    "<ask>",
    '<question header="준비물" multiple="true">무엇을 챙길까?</question>',
    '<option emoji="☂️" description="오후에 비 소식이 있어요">우산</option>',
    '<option description="햇빛이 강해요">모자</option>',
    "</ask>",
  ],
  [ASK_QUICK_PROBE]: [
    "점심을 골라 줘.",
    "",
    "<ask>",
    '<question header="점심">무엇을 먹을까?</question>',
    '<option emoji="🍲">김치찌개</option>',
    '<option emoji="🍛" recommended="true">돈가스</option>',
    '<option emoji="🥗">비빔밥</option>',
    "</ask>",
  ],
  [ASK_CHIPS_PROBE]: [
    "장 볼 것을 골라 줘.",
    "",
    "<ask>",
    '<question header="장보기" multiple="true">무엇을 살까?</question>',
    '<option emoji="🥛">우유</option>',
    "<option>계란</option>",
    "<option>두부</option>",
    "</ask>",
  ],
  [ASK_ROWS_PROBE]: [
    "출발 시각을 정해 줘.",
    "",
    "<ask>",
    '<question header="출발">언제 출발할까?</question>',
    '<option emoji="🌅" description="길이 덜 막혀요">아침 일찍</option>',
    '<option description="느긋하게 준비해요" recommended="true">점심 먹고</option>',
    "</ask>",
  ],
};

/** 결론 한 문장과 결제 3건, 합계, 차이가 담긴 영수증 결과 카드가 되는 답을 받는 글이다(warm-companion 스펙 REQ7). */
export const RESULT_RECEIPT_PROBE = "결과 카드 검사";

/** 값이 있는 항목 7개라 접힌 내역 결과 카드가 되는 답을 받는 글이다. */
export const RESULT_FOLDED_PROBE = "접힌 결과 카드 검사";
export const RESULT_FOCUS_PROBE = "내역과 합계 결과 카드 검사";
export const RESULT_SHORT_LIST_PROBE = "짧은 내역 결과 카드 검사";

/** 아침 브리핑 모양처럼 값 없는 항목만 있어 줄 목록 결과 카드가 되는 답을 받는 글이다. */
export const RESULT_LINES_PROBE = "브리핑 결과 카드 검사";

/** 항목 이름에 넣은 긴 주소가 링크로 보이는지 보는 글이다. 주소는 이름 상한(120자)보다 길다. */
export const RESULT_LINK_PROBE = "브리핑 링크 카드 검사";
export const RESULT_LINK_URL = `https://example.com/news/${"weekly-".repeat(20)}notice`;
export const RESULT_LINK_NAME = "주간 분배금 공시";
export const RESULT_LINK_ATTR = "https://example.com/blog/sandbox-settlement";

/** 상품 후보 결과 카드에 사진 칸이 있는 답을 받는 글이다(result-photo 스펙). 첫 항목은 사진을 받고 둘째는 받지 못한다. */
export const RESULT_PHOTO_PROBE = "상품 사진 카드 검사";
export const RESULT_PHOTO_URL =
  "https://img.example.com/vacuum-a.jpg?w=200&h=200";
export const RESULT_PHOTO_BROKEN_URL = "https://img.example.com/vacuum-b.jpg";

const RESULT_PROBE_OUTPUTS: Record<string, string[]> = {
  [RESULT_FOCUS_PROBE]: [
    '<result title="최근 주문 12건" focus="list" total="78,000원">',
    ...Array.from(
      { length: 12 },
      (_, i) => `<item emoji="🛍️" value="${i + 1},000원">주문 ${i + 1}</item>`,
    ),
    "</result>",
    "",
    '<result title="이번 달 합계" focus="total" total="6,000원">',
    '<item value="1,000원">양말</item>',
    '<item value="2,000원">모자</item>',
    '<item value="3,000원">장갑</item>',
    "</result>",
  ],
  [RESULT_SHORT_LIST_PROBE]: [
    '<result title="짧은 주문 내역" focus="list">',
    ...Array.from({ length: 5 }, (_, i) => `<item>주문 ${i + 1}</item>`),
    "</result>",
  ],
  [RESULT_RECEIPT_PROBE]: [
    "이번 달 올리브영에서 47,800원 썼어요.",
    "",
    '<result title="11월 올리브영 결제" total="47,800원" delta="+12,300원" since="지난달">',
    '<item emoji="🧴" note="11월 3일" value="23,400원">올리브영 강남점</item>',
    '<item note="11월 12일" value="15,200원">올리브영 온라인몰</item>',
    '<item note="11월 25일" value="9,200원">올리브영 역삼점</item>',
    "</result>",
  ],
  [RESULT_FOLDED_PROBE]: [
    "이번 달 장보기에 132,600원 썼어요.",
    "",
    '<result title="11월 장보기" total="132,600원" delta="-8,400원" since="지난달">',
    '<item note="11월 2일" value="18,200원">동네 마트</item>',
    '<item note="11월 6일" value="24,900원">온라인 장보기</item>',
    '<item note="11월 9일" value="12,300원">정육점</item>',
    '<item note="11월 14일" value="21,700원">동네 마트</item>',
    '<item note="11월 18일" value="9,800원">채소 가게</item>',
    '<item note="11월 23일" value="27,400원">온라인 장보기</item>',
    '<item note="11월 28일" value="18,300원">동네 마트</item>',
    "</result>",
  ],
  [RESULT_PHOTO_PROBE]: [
    "무선 청소기 후보 세 가지를 찾았어요.",
    "",
    '<result title="무선 청소기 후보">',
    '<item emoji="🧹" image="https://img.example.com/vacuum-a.jpg?w=200&amp;h=200" note="가볍고 흡입력이 좋아요" value="199,000원">청소기 A</item>',
    '<item emoji="🧹" image="https://img.example.com/vacuum-b.jpg" note="먼지통이 커요" value="149,000원">청소기 B</item>',
    '<item note="사진을 찾지 못했어요" value="129,000원">청소기 C</item>',
    "</result>",
  ],
  [RESULT_LINES_PROBE]: [
    "좋은 아침이에요. 오늘 챙길 것 세 가지예요.",
    "",
    '<result title="오늘 아침에 볼 것">',
    '<item emoji="💳" note="어제 카드 결제가 평소보다 많아 확인해 보면 좋아요">가계부</item>',
    '<item emoji="📈" note="보유 종목 하나가 어제 5% 넘게 올랐어요">증권</item>',
    '<item emoji="🌧️" note="오후에 비 소식이 있어 우산을 챙기세요">날씨</item>',
    "</result>",
  ],
  [RESULT_LINK_PROBE]: [
    "좋은 아침이에요. 오늘 볼 소식이 있어요.",
    "",
    '<result title="오늘 아침 브리핑">',
    `<item emoji="💵" href="${RESULT_LINK_ATTR}" note="전면 소식은 아니에요">써클 발표</item>`,
    `<item emoji="🪙" note="이번 주 분배 소식이에요">[${RESULT_LINK_NAME}](${RESULT_LINK_URL})</item>`,
    '<item href="javascript:alert(1)" note="주소가 아니라 글만 보여요">스크립트 주소</item>',
    "</result>",
  ],
};

/** Control Plane 이 추천 질문을 만들 때 입력 첫 줄에 두는 표지다. */
export const STARTER_MARK = "[추천 질문 만들기]";

/** 날이 바뀐 뒤 첫 메시지 앞에 Control Plane 이 보내는 요약 실행의 첫 줄이다. `RoomContext` 의 표지와 같다. */
export const ROOM_SUMMARY_MARK = "[대화 요약 요청]";

/** 추천 질문을 만드는 입력에 주는 답이다. 실제 모델처럼 JSON 문자열 배열 하나만 답한다. */
export const FAKE_STARTER_PROMPTS = [
  "이번 주 일정 정리해 줘",
  "장보기 목록 만들어 줘",
  "오늘 날씨 알려 줘",
  "가계부 요약해 줘",
];

export function specialOutputFor(input: string): string | null {
  if (input === EMPTY_ANSWER_PROBE || input === EMPTY_ANSWER_TWICE_PROBE)
    return " \n ";
  if (input.startsWith(STARTER_MARK)) {
    return JSON.stringify(FAKE_STARTER_PROMPTS);
  }
  if (ASK_PROBE_OUTPUTS[input]) {
    return ASK_PROBE_OUTPUTS[input].join("\n");
  }
  if (RESULT_PROBE_OUTPUTS[input]) {
    return RESULT_PROBE_OUTPUTS[input].join("\n");
  }
  if (input === ASK_CARD_PROBE) {
    return [
      "사진을 다 봤어. 두 가지만 알려 줘.",
      "",
      "<ask>",
      '<question header="식당 이름">어느 식당에 다녀왔어?</question>',
      "<option>행복담</option>",
      '<option description="사진의 간판 글자">행복한 담벼락</option>',
      '<question header="먹은 메뉴" multiple="true">무엇을 먹었어?</question>',
      "<option>국밥</option>",
      "<option>수육</option>",
      "</ask>",
    ].join("\n");
  }
  if (
    lastParagraph(input) === ARTIFACT_PROBE ||
    lastParagraph(input) === ARTIFACT_SAME_NAME_PROBE
  ) {
    return "초안을 만들었다.";
  }
  if (lastParagraph(input) === IMAGE_GENERATE_PROBE) {
    return IMAGE_GENERATE_ANSWER;
  }
  if (input === "마크다운 보안 검사") {
    return [
      "| 항목 | 값 |",
      "| --- | --- |",
      "| 표 | 정상 |",
      "",
      "<script>window.__unsafeAgentHtml = true</script>",
    ].join("\n");
  }
  if (input === "그림 보안 검사") {
    // 웹 페이지에 조종당한 모델이 쓸 수 있는 mermaid 블록이다. 화면은 이것을 실행하지 않아야 한다.
    return [
      "```mermaid",
      '%%{init: {"securityLevel": "loose", "flowchart": {"htmlLabels": true}}}%%',
      "flowchart TD",
      '  A["<img src=x onerror=window.__mermaidXss=1>"] --> B[끝]',
      "  click A call window.__mermaidClick()",
      '  click B href "javascript:window.__mermaidHref=1"',
      "```",
    ].join("\n");
  }
  if (input === "답 모양 검사") {
    return [
      "열이 나도 잘 먹고 잘 놀면 급하지 않습니다.",
      "",
      "## 집에서 할 수 있는 것",
      "",
      "물을 자주 먹입니다.",
      "옷은 얇게 입힙니다.",
      "",
      "> 해열제는 체중에 맞춥니다.",
      "",
      "| 상황 | 할 일 |",
      "| --- | --- |",
      "| 경련 | 119 |",
      "",
      "```mermaid",
      "flowchart TD",
      "  A[열] --> B{3개월 미만?}",
      "  B -- 예 --> C[응급실]",
      "```",
      "",
      "```mermaid",
      "이건 그림 문법이 아니다",
      "```",
      "",
      "### 출처",
      "",
      "- [NHS · 소아 발열 안내](https://example.com/fever)",
    ].join("\n");
  }
  if (input === "구분 줄 없는 표 검사") {
    return "번호 | 구분 | 금액\n1 | 식비 | 100\n2 | 교통 | 200\n3 | 기타 | 300";
  }
  if (input === "긴 칸 표 검사") {
    // 2026-12-03 운영 답처럼 칸에 문장이 든 3열 표와, 짧은 값이 든 열 여덟 개의 표다.
    const sentence =
      "외국인 순매수가 사흘째 이어지며 반도체 대형주가 지수를 끌어올렸고, 금리 인하 기대가 커지면서 성장주 전반으로 매수세가 번졌다는 해석이 많습니다.";
    return [
      "| 뉴스 | 해석 | 볼 것 |",
      "| --- | --- | --- |",
      `| 코스피 상승 | ${sentence} | 다음 주 금리 발표 |`,
      `| 환율 하락 | ${sentence} | 수출주 실적 |`,
      "",
      "| 종목 | 시가 | 고가 | 저가 | 종가 | 등락률 | 거래량 | 시가총액 |",
      "| --- | --- | --- | --- | --- | --- | --- | --- |",
      "| 가 | 71,200 | 72,900 | 70,800 | 72,500 | +1.83% | 12,345,678 | 432조 |",
      "| 나 | 181,000 | 185,500 | 179,000 | 184,000 | -0.54% | 2,345,678 | 134조 |",
    ].join("\n");
  }
  if (input === "긴 답 스트림 검사") {
    return Array.from(
      { length: 80 },
      (_, index) => `${index + 1}번째 긴 답 줄`,
    ).join("\n\n");
  }
  if (input === "코드 블록 검사") {
    return [
      "```java",
      "public class Greeting {",
      "  // 인사 횟수",
      "  private static final int COUNT = 3;",
      "  void greet() {",
      '    System.out.println("안녕하세요");',
      "  }",
      "}",
      "```",
    ].join("\n");
  }
  return null;
}

export function withoutAskGuide(instructions: string): string {
  const start = instructions.indexOf(ASK_GUIDE_HEADER);
  if (start < 0) return instructions;
  const last = instructions.indexOf(ASK_GUIDE_LAST_LINE, start);
  if (last < 0) {
    // 안내의 마지막 줄이 바뀐 것이다. 끝을 짐작해 뒤에 붙은 다시 생성 지시까지 지우지 말고 곧바로 드러낸다.
    throw new Error(
      `묻는 형식 안내의 끝 줄 "${ASK_GUIDE_LAST_LINE}" 을 찾지 못했다. AskFormat.GUIDE 와 맞춘다`,
    );
  }
  const lineEnd = instructions.indexOf("\n", last);
  const end = lineEnd < 0 ? instructions.length : lineEnd;
  return (
    instructions.slice(0, start).replace(/\n+$/, "") + instructions.slice(end)
  ).replace(/^\n+/, "");
}

/** 단계가 붙은 부탁의 안내를 뺀다. 끝 줄이 바뀌었으면 짐작하지 않고 곧바로 드러낸다. */
export function withoutTaskStepsGuide(instructions: string): string {
  const start = instructions.indexOf(TASK_STEPS_GUIDE_HEADER);
  if (start < 0) return instructions;
  const last = instructions.indexOf(TASK_STEPS_GUIDE_LAST_LINE, start);
  if (last < 0) {
    throw new Error(
      `단계 안내의 끝 줄 "${TASK_STEPS_GUIDE_LAST_LINE}" 을 찾지 못했다. TaskStepsGuide.GUIDE 와 맞춘다`,
    );
  }
  const lineEnd = instructions.indexOf("\n", last);
  const end = lineEnd < 0 ? instructions.length : lineEnd;
  return (
    instructions.slice(0, start).replace(/\n+$/, "") + instructions.slice(end)
  ).replace(/^\n+/, "");
}

/**
 * Control Plane 이 instructions 맨 앞에 붙이는 모델 지침 절의 제목이다. 붙는 순서대로 둔다.
 * 「# 이 서비스의 기능」 은 모든 실행에 붙고 `ServiceConceptsInstructions` 의 상수다. 「# 최신 정보와 출처」, `VerifyBeforeAnswerInstructions` 의 「# 확인을 마치고 답하기」, `ReportedProblemInstructions` 의 「# 문제를 말하면 고치기」, `InstructionCatalog.CONNECTED_FACTS`(글은 `instructions/connected-facts.md`) 의 「# 선택을 바꿀 사실 알리기」 는 대화 실행에만 붙는다.
 * 「# 기억」, 「# 개인 지식」, 「# 작업 마무리」 는 `MemoryInstructions` 의 상수이고 `memory_remember` 를 받는 실행에만 붙는다. 「# 일정」 은 `CalendarInstructions` 의 상수이고 같은 실행에 붙는다. 「# 딸린 기록 맞추기」 와 「# 이어서 할 일」 도 `MemoryInstructions` 의 상수이고 사람이 시작한 일의 대화 답과 결과 답에만 붙는다. 절 본문의 빈 줄과 `##` 하위 제목은 그 절에 남는다.
 * 「# 정리된 결과」, 「# 도구가 실패했을 때」 는 `ResultBlockInstructions`, `ToolFailureInstructions` 의 상수이고, 「# 승인 카드」, 「# 다시 로그인」, 「# 연결 카드」 는 `ApprovalCardInstructions` 의 세 상수다. 「# 작업 지식」 은 `TaskKnowledgeInstructions` 의 상수이고 모든 실행에 붙으며, Control Plane 이 저장소 playbook 사이트 줄을 같은 단락 끝에 붙인다. 작업 지식 절은 승인 카드 뒤, 서비스 개념 목록 앞에 온다. 순서는 `SharedInstructions` 의 절 목록과 같아야 한다. 그룹이 고친 절은 대역이 쓰는 기본값과 다를 수 있다. 절이 늘었는데 여기 없으면 그 절부터 답에 섞여 저장된 답을
 * 비교하는 검사가 한꺼번에 깨진다. `test/e2e/unit/fake-hermes-controls.test.ts` 가 둘을 맞춰 본다.
 */
export const MODEL_GUIDE_HEADERS = [
  "# 답변 형식",
  "# 정리된 결과",
  "# 도구 호출",
  "# 도구가 실패했을 때",
  "# 승인 카드",
  "# 다시 로그인",
  "# 연결 카드",
  "# 작업 지식",
  "# 이 서비스의 기능",
  "# 최신 정보와 출처",
  "# 확인을 마치고 답하기",
  "# 문제를 말하면 고치기",
  "# 선택을 바꿀 사실 알리기",
  "# 기억",
  "# 개인 지식",
  "# 일정",
  "# 딸린 기록 맞추기",
  "# 이어서 할 일",
  "# 작업 마무리",
] as const;

/**
 * 공통 지침 뒤에 이어질 수 있는 구역의 제목 앞부분이다. 여기서 지침을 멈춘다.
 * 기억 요약, 그룹이 함께 아는 것, 질문과 관련된 기억, 색인, 맡길 수 있는 에이전트, 비서 이름, 물을 때 안내가 해당한다.
 */
const GUIDE_TAIL_PREFIXES = [
  "# 지금 묻는 사람",
  "# 우리 그룹이 함께 아는 것",
  "# 질문과 관련된 기억",
  "# 더 물어볼 수 있는 것",
  "# 맡길 수 있는 에이전트",
  "# 너의 이름",
  "# 사용자에게 물을 때",
];

/**
 * 모델 지침은 답에 복사하지 않고, 그 뒤의 Memory 본문과 제목 없는 지시는 남긴다.
 * 알려진 절은 제목 다음에 빈 줄이 있는 것만 센다. 본문에 같은 제목을 빈 줄 없이 적어도 뒤의 실제 절까지 함께 뺀다.
 * 다음 알려진 절이 없으면 기억 구역 앞에서 멈추고, 그것도 없으면 `##` 와 절 안의 `# ` 제목은 그 절에 포함하고 제목 없는 문단 앞에서 멈춘다.
 */
export function withoutResponseGuide(instructions: string): string {
  let rest = instructions;
  while (guideHeaderAt(rest, 0)) {
    const header = MODEL_GUIDE_HEADERS.find((item) =>
      rest.startsWith(`${item}\n\n`),
    );
    if (!header) break;
    rest = rest
      .slice(endOfGuideSection(rest, header.length + 2))
      .replace(/^\n+/, "");
  }
  return rest;
}

function guideHeaderAt(text: string, at: number): boolean {
  return MODEL_GUIDE_HEADERS.some((header) =>
    text.startsWith(`${header}\n\n`, at),
  );
}

function endOfGuideSection(text: string, from: number): number {
  const known = earliestGuideHeader(text, from);
  if (known < text.length) return known;
  const tail = earliestTailHeading(text, from);
  if (tail < text.length) return tail;
  return endBeforeUntitledTail(text, from);
}

/** 제목 다음이 빈 줄인 알려진 절만 경계로 본다. 본문 예시의 한 줄 제목은 경계가 아니다. */
function earliestGuideHeader(text: string, from: number): number {
  let earliest = text.length;
  for (const header of MODEL_GUIDE_HEADERS) {
    const marker = `\n\n${header}`;
    let at = text.indexOf(marker, from);
    while (at >= 0) {
      const after = at + marker.length;
      if (after === text.length || text.startsWith("\n\n", after)) {
        if (at < earliest) earliest = at;
        break;
      }
      at = text.indexOf(marker, at + 1);
    }
  }
  return earliest;
}

/** 기억 구역처럼 공통 지침 뒤에 오는 제목이다. 그 제목 앞의 `\n\n` 에서 멈춘다. */
function earliestTailHeading(text: string, from: number): number {
  let earliest = text.length;
  const consider = (headingAt: number) => {
    if (!isTailHeading(text, headingAt)) return;
    const boundary = headingAt === from ? headingAt : headingAt - 2;
    if (boundary < earliest) earliest = boundary;
  };
  consider(from);
  let at = text.indexOf("\n\n# ", from);
  while (at >= 0) {
    consider(at + 2);
    at = text.indexOf("\n\n# ", at + 3);
  }
  return earliest;
}

function isTailHeading(text: string, at: number): boolean {
  if (!text.startsWith("# ", at) || text.startsWith("## ", at)) return false;
  const lineEnd = text.indexOf("\n", at);
  const line = text.slice(at, lineEnd < 0 ? text.length : lineEnd);
  return GUIDE_TAIL_PREFIXES.some((prefix) => line.startsWith(prefix));
}

/** `##` 한 덩어리와 절 안의 `# ` 제목은 포함하고, 제목 없는 문단이나 뒤 구역 제목 앞에서 멈춘다. */
function endBeforeUntitledTail(text: string, from: number): number {
  let scan = from;
  while (scan < text.length) {
    if (
      startsWithSubheading(text, scan) ||
      startsWithInnerHeading(text, scan)
    ) {
      const paragraphEnd = endOfOwnedParagraph(text, scan);
      if (paragraphEnd < 0) return text.length;
      const next = paragraphEnd + 2;
      if (next >= text.length) return text.length;
      if (
        startsWithSubheading(text, next) ||
        startsWithInnerHeading(text, next)
      ) {
        scan = next;
        continue;
      }
      return paragraphEnd;
    }
    const nextBreak = text.indexOf("\n\n", scan);
    if (nextBreak < 0) return text.length;
    const next = nextBreak + 2;
    if (
      startsWithSubheading(text, next) ||
      startsWithInnerHeading(text, next)
    ) {
      scan = next;
      continue;
    }
    return nextBreak;
  }
  return text.length;
}

function endOfOwnedParagraph(text: string, headingAt: number): number {
  const lineEnd = text.indexOf("\n", headingAt);
  if (lineEnd < 0) return -1;
  const paragraphStart = text.startsWith("\n", lineEnd + 1)
    ? lineEnd + 2
    : lineEnd + 1;
  return text.indexOf("\n\n", paragraphStart);
}

function startsWithSubheading(text: string, at: number): boolean {
  return text.startsWith("## ", at);
}

function startsWithInnerHeading(text: string, at: number): boolean {
  if (!text.startsWith("# ", at) || text.startsWith("## ", at)) return false;
  const lineEnd = text.indexOf("\n", at);
  const line = text.slice(at, lineEnd < 0 ? text.length : lineEnd);
  if (GUIDE_TAIL_PREFIXES.some((prefix) => line.startsWith(prefix)))
    return false;
  return !MODEL_GUIDE_HEADERS.some((header) => line === header);
}

/** 비서의 루트 turn 지시 끝(날짜 줄 앞)에 붙는 작업 보드 구역의 제목이다. `WorkTreeSection.TITLE` 과 같아야 한다. */
export const OPEN_WORK_HEADER = "# 지금 맡았거나 챙기는 일";

/**
 * 작업 보드 구역을 뺀다. 구역은 turn 전용 지시의 마지막 구역이라 날짜 줄을 뺀 뒤에는 제목부터 끝까지다. 작업 목록이 되돌린 답에 섞여 답을 비교하는 검사가 깨지지 않게
 * 한다.
 */
export function withoutOpenWork(instructions: string): string {
  const start = instructions.indexOf(OPEN_WORK_HEADER);
  if (start < 0) return instructions;
  return instructions.slice(0, start).replace(/\n+$/, "");
}

/** 대화 실행의 turn 전용 지시 끝에 붙는 오늘 날짜 줄이다. `TurnDate.line` 의 모양과 같아야 한다. */
const TURN_DATE_LINE =
  /(?:^|\n+)오늘은 \d{4}년 \d{1,2}월 \d{1,2}일 \S요일이다\(한국 시간\)\.[^\n]*$/;

/** 오늘 날짜 줄을 뺀다. 날마다 바뀌는 글이 되돌린 답에 섞여 저장된 답을 비교하는 검사가 깨지지 않게 한다. */
export function withoutTurnDate(instructions: string): string {
  return instructions.replace(TURN_DATE_LINE, "");
}

/**
 * 대화 turn 의 지시문 끝에 붙는 맡길 수 있는 에이전트 구역의 제목이다. `DelegationTargetsInstructions.HEADER` 와 같아야 한다.
 * 구역은 제목, 빈 줄, 규칙 단락, 빈 줄, `- [` 로 시작하는 목록 줄과 잘렸을 때의 안내 줄이다.
 */
export const DELEGATION_TARGETS_HEADER = "# 맡길 수 있는 에이전트";

/** 잘렸을 때 구역 끝에 붙는 안내 줄이다. `DelegationTargetsInstructions.TRUNCATED` 와 같아야 한다. */
export const DELEGATION_TARGETS_TRUNCATED =
  "목록에 없는 에이전트는 agent_list 로 본다.";

/**
 * 맡길 수 있는 에이전트 구역을 뺀다. 요청자에게 다른 에이전트가 있는 시나리오에서 그 목록이 되돌린 답에 섞이지 않게 한다.
 * 구역 앞뒤의 다른 글은 그대로 둔다.
 */
export function withoutDelegationTargets(instructions: string): string {
  const start = instructions.indexOf(DELEGATION_TARGETS_HEADER);
  if (start < 0) return instructions;
  const ruleStart = start + DELEGATION_TARGETS_HEADER.length + 2;
  const listStart = instructions.indexOf("\n\n", ruleStart);
  if (listStart < 0) return instructions.slice(0, start).replace(/\n+$/, "");
  let end = listStart + 2;
  while (end < instructions.length) {
    const lineEnd = instructions.indexOf("\n", end);
    const line = instructions.slice(
      end,
      lineEnd < 0 ? instructions.length : lineEnd,
    );
    if (!line.startsWith("- [") && line !== DELEGATION_TARGETS_TRUNCATED) break;
    end = lineEnd < 0 ? instructions.length : lineEnd + 1;
  }
  const before = instructions.slice(0, start).replace(/\n+$/, "");
  const after = instructions.slice(end).replace(/^\n+/, "");
  return before && after ? `${before}\n\n${after}` : before + after;
}

/** Control Plane `AssistantNameInstructions.HEADER` 와 같은 글이다. 이름을 지은 기본 비서의 turn 끝에 붙는다(agent-avatar spec REQ3). */
export const ASSISTANT_NAME_HEADER = "# 너의 이름";

/**
 * 비서 이름 구역(머리와 그 아래 두 줄)을 뺀다. 테스트 사용자의 기본 비서는 이름이 profile 이름이라 지은 이름으로 취급되고, 답에 지시를 되돌려 넣는 검사가
 * 이 구역 때문에 흔들리지 않게 한다.
 */
export function withoutAssistantName(instructions: string): string {
  const start = instructions.indexOf(ASSISTANT_NAME_HEADER);
  if (start < 0) return instructions;
  let end = start;
  for (let line = 0; line < 3 && end >= 0; line++) {
    end = instructions.indexOf("\n", end + 1);
  }
  const before = instructions.slice(0, start).replace(/\n+$/, "");
  const after = end < 0 ? "" : instructions.slice(end).replace(/^\n+/, "");
  return before && after ? `${before}\n\n${after}` : before + after;
}

/**
 * 입력의 마지막 단락이다. 기본 대화의 turn 은 앞에 맥락 단락(대화방 요약 알림 줄, 이어 받은 결과 등)이 붙을 수 있어, 검사 글은 마지막 단락으로 알아본다.
 */
export function lastParagraph(input: string): string {
  return input.split("\n\n").at(-1) ?? input;
}

/** Control Plane 이 모든 실행 입력 맨 앞에 붙이는 결과물 폴더 단락의 첫 줄이다. `ArtifactService` 와 같아야 한다. */
export const ARTIFACT_HEADER = "[결과물 폴더]";

/** 결과물 폴더 단락 바로 뒤에 붙는 스킬 관리 단락의 첫 줄이다. `SkillAgentNotice` 와 같아야 한다. */
export const SKILL_NOTICE_HEADER = "[스킬 관리]";

/**
 * 입력 맨 앞의 결과물 폴더 단락과 그 뒤의 스킬 관리 단락을 떼고, 결과물 폴더 단락의 둘째 줄인 폴더를 함께 돌려준다.
 *
 * <p>단락은 각각 빈 줄 하나로 끝난다. 맨 앞에 결과물 폴더 단락이 없으면 아무것도 떼지 않는다. Chief 는 요청 본문 안에서 이 단락을
 * 받아 맨 앞이 아니므로 그대로 둔다. 떼지 않으면 입력을 글자 그대로 견주는 분기와 입력을 되돌려 주는 답이 모두
 * 어긋난다.
 */
export function splitArtifactPreamble(input: string): {
  folder?: string;
  conversationId?: string;
  rest: string;
} {
  // 위임 실행은 결과물 폴더 단락 없이 질문과 관련된 기억 글로 시작할 수 있다. 그 글은 [맡은 작업] 표지 앞까지 뗀다
  if (!input.startsWith(`${ARTIFACT_HEADER}\n`))
    return {
      rest: input.startsWith(TURN_MEMORY_HEADER) ? userText(input) : input,
    };
  const end = input.indexOf("\n\n");
  if (end < 0) return { rest: input };
  const lines = input.slice(0, end).split("\n");
  const identifier = lines.find((line) => line.startsWith("대화 식별자: "));
  let rest = input.slice(end + 2);
  if (rest.startsWith(`${SKILL_NOTICE_HEADER}\n`)) {
    const noticeEnd = rest.indexOf("\n\n");
    if (noticeEnd >= 0) rest = rest.slice(noticeEnd + 2);
  }
  // 혼자 쓰는 에이전트는 스킬 단락 뒤에 작업 폴더 단락을 받는다(`WorkFolderNotice`)
  if (rest.startsWith(`${WORK_FOLDER_HEADER}\n`)) {
    const folderEnd = rest.indexOf("\n\n");
    if (folderEnd >= 0) rest = rest.slice(folderEnd + 2);
  }
  return {
    folder: lines[1],
    conversationId: identifier?.slice("대화 식별자: ".length),
    rest: userText(rest),
  };
}

/** 혼자 쓰는 에이전트의 실행 입력에 붙는 작업 폴더 단락의 머리 줄이다. `WorkFolderNotice` 의 글과 같다. */
const WORK_FOLDER_HEADER = "[작업 폴더]";

/**
 * 첫 턴에 이 글을 보내면 그 run 안에서 `artifact_write` 로 가계부 HTML 을 결과물 폴더에 쓰고 `file_space_put` 으로 「내 파일」 에 넣는다.
 * 도구 결과의 text 를 답으로 돌려준다.
 */
export const FILE_SPACE_PUT_PROBE = "MCP 내 파일 넣기 검사";
/** 넣기 검사가 쓰는 가계부의 제목과 보이는 글이다. */
export const FILE_SPACE_TITLE = "가계부 검사 4821";
export const FILE_SPACE_FACT = "11월 식비 합계 12,345원";

/**
 * 이 글과 빈칸 뒤의 찾을 낱말을 보내면 `file_space_search` 로 찾고, 결과의 첫 link 로 `file_space_read` 를 불러 읽은 결과 text 를 답으로 돌려준다.
 * 비서가 "내 파일의 ~ 보고 알려 줘" 를 받았을 때 도는 차례다(file-space-read 스펙 REQ7).
 */
export const FILE_SPACE_READ_PROBE = "MCP 내 파일 읽기 검사";

/** Control Plane 이 사용자 글 앞에 붙이는 단락의 표지다. `MentionInputs` 와 `AttachmentService` 의 글과 같다. */
const USER_MESSAGE_LABEL = "[사용자 메시지]\n";
/** 위임 실행에서 질문과 관련된 기억 글 뒤에 맡은 작업 글이 시작하는 곳을 알리는 표지다. `AgentRunner.TASK_LABEL` 과 같은 글이다. */
const TASK_LABEL = "[맡은 작업]\n";
/** 질문과 관련된 기억 글의 머리 줄이다. `MemorySearchSection.HEADER` 의 첫 줄과 같다. */
const TURN_MEMORY_HEADER = "[질문과 관련된 기억]\n";
const PHOTO_REFERENCE_HEADER = "[이 대화의 사진 참조]\n";

/**
 * 사용자 글 앞의 단락을 떼고 사용자 글만 남긴다. 위임 실행은 질문과 관련된 기억 글 뒤의 `[맡은 작업]` 표지 앞까지를 뗀다. 대화가 기본 대화 하나라 앞 시나리오의 사진 참조, 대화방의 어제까지 요약, 이어
 * 전하는 맡긴 결과가 검사 문구 앞에 붙을 수 있다. 검사 문구는 빈 줄이 없는 한 줄이다.
 */
function userText(rest: string): string {
  const userAt = rest.lastIndexOf(USER_MESSAGE_LABEL);
  const taskAt = rest.lastIndexOf(TASK_LABEL);
  const [at, label] =
    userAt >= taskAt ? [userAt, USER_MESSAGE_LABEL] : [taskAt, TASK_LABEL];
  const text = at < 0 ? rest : rest.slice(at + label.length);
  return text.startsWith(PHOTO_REFERENCE_HEADER)
    ? text.slice(text.lastIndexOf("\n\n") + 2)
    : text;
}

/** HTML 이 부르는 사진이다. 1픽셀짜리 PNG 다. */
export const ONE_PIXEL_PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=",
  "base64",
);

/**
 * 에이전트가 초안을 만든 것처럼 폴더에 쓴다.
 *
 * <p>스크립트 한 줄을 품는다. 화면 검사가 제목이 바뀌지 않은 것으로 스크립트가 돌지 않았음을 본다.
 */
export function writeArtifactDraft(folder: string): void {
  const draft = join(folder, "초안");
  mkdirSync(draft, { recursive: true });
  writeFileSync(
    join(draft, "index.html"),
    [
      "<!doctype html>",
      '<html><head><meta charset="utf-8"><title>초안</title></head>',
      '<body><h1>초안</h1><img src="photo.png" alt="사진">',
      '<script>document.title="스크립트가 돌았다"</script>',
      "</body></html>",
    ].join("\n"),
  );
  writeFileSync(join(draft, "photo.png"), ONE_PIXEL_PNG);
}

/** 이름이 같은 두 결과물을 서로 다른 상위 폴더에 쓴다. 답 아래 줄과 패널 머리가 같은 이름을 쓰는지 보려는 입력이다. */
export function writeSameNameArtifacts(folder: string): void {
  for (const parent of ["가", "나"]) {
    const draft = join(folder, parent, "초안");
    mkdirSync(draft, { recursive: true });
    writeFileSync(
      join(draft, "index.html"),
      `<!doctype html><html><head><meta charset="utf-8"><title>초안</title></head><body><h1>${parent}</h1></body></html>`,
    );
  }
}

/**
 * 게시된 디렉터리에서 스킬 이름과 설명을 읽는다.
 *
 * <p>실제 Hermes 처럼 `SKILL.md` 앞머리의 `name` 과 `description` 을 쓴다. 없는 디렉터리는 오류 없이
 * 건너뛴다. 게시 전에 디렉터리가 있는지 보는 것은 설정 쓰기 쪽이다.
 */
export function readPublishedSkills(
  dirs: readonly string[],
): { name: string; description: string }[] {
  const found: { name: string; description: string }[] = [];
  for (const dir of dirs) {
    if (!existsSync(dir)) continue;
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      if (!entry.isDirectory()) continue;
      const skillMd = join(dir, entry.name, "SKILL.md");
      if (!existsSync(skillMd)) continue;
      const frontmatter =
        readFileSync(skillMd, "utf-8").match(
          /^---\r?\n([\s\S]*?)\r?\n---/,
        )?.[1] ?? "";
      found.push({
        name: frontmatter.match(/^name:\s*(.+)$/m)?.[1]?.trim() ?? entry.name,
        description:
          frontmatter.match(/^description:\s*(.+)$/m)?.[1]?.trim() ?? "",
      });
    }
  }
  return found;
}
