import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";

/**
 * 쇼핑 담당의 탐색량은 모델이 정한다(purchase-flow 스펙 REQ10, DECISION13). 스킬과 도구 설명에 검색 횟수나 상세 읽기 개수의
 * 숫자 한도를 다시 넣지 않게 지킨다. 도구가 한 번에 읽는 양(결제 15건, 검색어 100자)은 도구의 성질이라 이 검사가 보지 않는다.
 */
const SKILL = readFileSync(
  new URL("../skills/naver-shopping/SKILL.md", import.meta.url),
  "utf8",
);
const PLAYBOOK = readFileSync(
  new URL(
    "../../../backend/core/src/main/resources/playbooks/naver-shopping-seed-20261204150033/PLAYBOOK.md",
    import.meta.url,
  ),
  "utf8",
);
const MANIFEST = JSON.parse(
  readFileSync(new URL("../assistant.json", import.meta.url), "utf8"),
) as { tools: Record<string, { description: string }> };

/** 호출 횟수와 후보 개수를 숫자로 묶는 표현. */
const LIMIT_PATTERNS = [
  /[0-9]+\s*번까지/,
  /최대\s*[0-9]+\s*개/,
  /[0-9]+\s*개까지\s*(골라|읽|확인)/,
  /호출 한도/,
  /한 번 더 부를 수 있다/,
];

test("스킬과 도구 설명에 검색과 상세 읽기의 숫자 한도가 없다", () => {
  const texts = [
    SKILL,
    PLAYBOOK,
    ...Object.values(MANIFEST.tools).map((tool) => tool.description),
  ];
  for (const pattern of LIMIT_PATTERNS)
    for (const body of texts) expect(body).not.toMatch(pattern);
});

test("자주 산 상품은 지난 구매 내역을 먼저 찾고, 못 찾으면 알린 뒤 상품 찾기로 이어 간다", () => {
  expect(PLAYBOOK).toContain(`"자주 산 ○○" 처럼 지난 구매를 가리키면`);
  expect(PLAYBOOK).toContain(
    "지난 구매 내역 찾기(`find_shopping_purchases`)를 먼저 부른다",
  );
  expect(PLAYBOOK).toContain(
    "묻지 않고 찾지 못했다고 알린 뒤 상품 찾기로 이어 간다",
  );
  expect(PLAYBOOK).toContain("최근 구매가(`amount_krw`), 구매 날짜(`paid_at`)");
});

test("스킬이 상품 탐색을 시작하기 전에 작업 지식 읽기를 안내한다", () => {
  expect(SKILL).toContain("`task_knowledge_read`");
  expect(SKILL).toContain("`site: naver-shopping`");
});

test("그만 찾은 때와 까닭을 답에 쓰게 한다", () => {
  expect(PLAYBOOK).toContain("그만 찾은 까닭");
});
