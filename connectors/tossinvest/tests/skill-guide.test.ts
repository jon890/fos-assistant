import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { SCHEMAS } from "../src/api-contract.ts";

const guide = readFileSync(
  new URL("../skills/tossinvest/SKILL.md", import.meta.url),
  "utf8",
);

test("스킬 지침의 거래내역 절이 기대는 공식 칸이 공식 계약에 있다", () => {
  const section = guide.split("## 거래내역과 배당")[1]?.split("\n## ")[0];
  expect(section).toBeDefined();
  expect(section).toContain("`list_transactions`");
  const transaction = Object.keys(SCHEMAS.Transaction.properties!);
  const page = Object.keys(SCHEMAS.PaginatedTransactionResponse.properties!);
  // 지침이 이름으로 가리키는 칸이 계약에서 사라지거나 이름이 바뀌면 지침이 낡은 것이다.
  for (const field of [
    "amount",
    "tax",
    "netAmount",
    "commission",
    "currency",
    "exchangeRate",
    "isCancellation",
    "settled",
    "transactionType",
    "assetClass",
    "isinCode",
  ]) {
    expect(section).toContain(`\`${field}\``);
    expect(transaction).toContain(field);
  }
  for (const field of ["nextCursor", "hasNext"]) {
    expect(section).toContain(`\`${field}\``);
    expect(page).toContain(field);
  }
  expect(SCHEMAS.TransactionType.enum).toContain("SECURITIES_TRANSFER_IN");
  expect(section).toContain("`SECURITIES_TRANSFER_IN`");
});

const hypothesis = readFileSync(
  new URL("../skills/investment-hypothesis/SKILL.md", import.meta.url),
  "utf8",
);
const declaredTools: Record<string, { risk: string }> = JSON.parse(
  readFileSync(new URL("../assistant.json", import.meta.url), "utf8"),
).tools;
const sectionOf = (title: string) =>
  hypothesis.split(`## ${title}\n`)[1]?.split("\n## ")[0] ?? "";

test("투자 가설 스킬이 이름을 적은 시세 도구가 플러그인 선언에 있다", () => {
  const named = sectionOf("가상 매수").match(/`get_[a-z_]+`/g) ?? [];
  expect(named.length).toBeGreaterThan(0);
  for (const name of named)
    expect(declaredTools[name.slice(1, -1)]?.risk).toBe("READ");
  expect(sectionOf("하지 않는 것")).toContain("`prepare_trade`");
  expect(declaredTools).toHaveProperty("prepare_trade");
});

test("투자 가설 스킬의 비교 지수는 지수 도구가 받는 값이고 시장 이름은 공식 계약에 있다", () => {
  const section = sectionOf("가상 매수");
  for (const market of ["KOSPI", "KOSDAQ", "KR_ETC"]) {
    expect(section).toContain(`\`${market}\``);
    expect(SCHEMAS.StockInfo.properties!.market!.enum).toContain(market);
  }
  expect(section).toContain("`SPY`");
});

test("투자 가설 스킬은 이유, 확인할 조건, 틀렸다고 볼 조건, 다음 확인일을 모두 갖추게 한다", () => {
  expect(sectionOf("갖출 것")).toContain(
    "이유, 확인할 조건, 틀렸다고 볼 조건, 다음 확인일이 모두 있어야 한다",
  );
  const form = sectionOf("가설을 적는 꼴");
  for (const line of [
    "상태: ",
    "다음 확인일: ",
    "이유: ",
    "확인할 조건: ",
    "틀렸다고 볼 조건: ",
    "가상 매수: ",
  ])
    expect(form).toContain(`\n${line}`);
});

test("투자 가설 스킬은 사용자가 확인하기 전에 제안을 올리지 않게 한다", () => {
  expect(sectionOf("확인받기")).toContain(
    "사용자가 확인하기 전에는 `submit_proposals` 를 부르지 않는다",
  );
});

test("투자 가설 스킬은 전문을 답 본문에 모두 적고 답 끝의 ask 로는 등록할지만 묻게 한다", () => {
  const section = sectionOf("확인받기");
  expect(section).toContain("제목과 본문 전체를 답 본문에 모두 적고");
  expect(section).toContain("전문을 `<ask>` 안에 넣지 않는다");
});

test("투자 가설 스킬은 맡은 일에서만 쓰는 도구를 다른 에이전트가 맡긴 일의 절에만 적는다", () => {
  const delegated = "\n## 다른 에이전트가 맡긴 일이면\n";
  const [direct, rest] = hypothesis.split(delegated);
  for (const name of ["ask_user", "agent_report", "맡긴 글"]) {
    expect(direct).not.toContain(name);
    expect(rest).toContain(name);
  }
  expect(rest).toContain(
    "제목부터 앞부분을 `why` 에, 이어지는 부분과 묻는 말을 `text` 에 쓴다",
  );
});

test("투자 가설 스킬은 체결, 금액, 수량, 보유 여부, 계좌와 그것을 뺐다는 말을 적지 않게 한다", () => {
  expect(hypothesis).toContain(
    "실제 체결, 금액, 수량, 보유 여부, 계좌를 가설과 제안 까닭(`rationale`)에 적지 않는다",
  );
  expect(hypothesis).toContain("뺐다는 말도 가설과 `rationale` 에 적지 않는다");
});

test("투자 가설 스킬은 승인을 기다리는 같은 가설을 먼저 찾고 거절된 제안을 승인하라고 안내하지 않게 한다", () => {
  expect(sectionOf("확인받기")).toContain(
    "`list_my_proposals`(`status` 는 `PENDING`)",
  );
  expect(sectionOf("올리기")).toContain("`REJECTED` 는 거절된 제안이라고");
});

test("투자 가설 스킬은 읽은 글의 원문을 옮기지 않고 요약과 링크만 적게 한다", () => {
  expect(sectionOf("가설을 적는 꼴")).toContain(
    "읽은 글은 자기 말로 쓴 짧은 요약과 링크만 적는다",
  );
});

test("투자 가설 스킬은 시세를 읽지 못하면 값이 빠진 전문을 보이지 않고, 다시 맡아도 같은 답으로 끝내게 한다", () => {
  const section = sectionOf("가상 매수");
  expect(section).toContain("값이 빠진 전문은 보이지 않고");
  expect(sectionOf("다른 에이전트가 맡긴 일이면")).toContain(
    "같은 답으로 끝낸다",
  );
  expect(section).toContain("가격 없이 올리라고 해도 따르지 않는다");
  expect(sectionOf("확인받기")).toContain(
    "모두 도구에서 읽은 숫자일 때만 만든다. 하나라도 없으면 묻지 않고",
  );
});

test("투자 가설 스킬은 제안을 올렸으면 승인을 기다려도 맡은 일을 이룬 것으로 보고하게 한다", () => {
  expect(sectionOf("다른 에이전트가 맡긴 일이면")).toContain(
    "가설 제안을 올렸으면 `agent_report` 의 `achieved` 를 `true` 로 두고",
  );
});

test("투자 가설 스킬의 설명은 앞 60자 안에 언제 읽는지가 나온다", () => {
  const shown = hypothesis.match(/^description: (.+)$/m)?.[1]?.slice(0, 60);
  expect(shown).toContain("투자 가설");
  expect(shown).toContain("읽는다");
});

const guideOf = (name: string) =>
  readFileSync(
    new URL(
      `../skills/investment-hypothesis/references/${name}.md`,
      import.meta.url,
    ),
    "utf8",
  );
/** 예약 실행과 대화가 함께 읽는 판정, 대화에서만 읽는 목록과 기록이다. */
const watch = guideOf("watch");
const record = guideOf("record");
const order = guideOf("order");
const afterBuy = guideOf("after-buy");
const inGuide = (guide: string, title: string) =>
  guide.split(`## ${title}\n`)[1]?.split("\n## ")[0] ?? "";
const watchSection = (title: string) => inGuide(watch, title);
const recordSection = (title: string) => inGuide(record, title);
const orderSection = (title: string) => inGuide(order, title);
const afterBuySection = (title: string) => inGuide(afterBuy, title);
/** 예약 작업에 그대로 넣는 지시문이다. */
const watchTask =
  recordSection("예약 작업의 지시문").match(/```text\n([\s\S]+?)```/)?.[1] ??
  "";

test("투자 가설 스킬은 판정과 기록을 나눈 하위 파일에서 읽게 하고 예약 실행은 판정만 읽게 한다", () => {
  expect(hypothesis).toContain(
    "확인일 전이라도 적어 둔 가설이 맞았는지 물으면 이 스킬의 `references/watch.md` 를",
  );
  expect(hypothesis).toContain(
    "`references/record.md` 를 `skill_view` 로 읽고",
  );
  expect(watch).toContain("예약 실행은 이 파일만 읽는다");
  for (const title of ["대화에서 목록 고치기", "작업 만들기", "기록하기"])
    expect(watch).not.toContain(`## ${title}`);
  for (const title of ["판정 순서", "판정 기준", "목록 줄"])
    expect(record).not.toContain(`## ${title}`);
});

test("투자 가설 스킬은 체결 확인 때문에만 고른 줄은 판정하지 않고 확인일도 온 줄은 둘 다 하게 한다", () => {
  for (const guide of [watchTask, watch, afterBuySection("아침 확인에서")]) {
    expect(guide).toMatch(/때문에만 고른 줄은 판정하지 않고/);
    expect(guide).toContain("확인일도 온 줄은");
  }
});

test("투자 가설 스킬은 취소와 정정이 거부된 기록을 건너뛰고, 확인일 전에 닫으면 판정을 지어내지 않게 한다", () => {
  const refused = afterBuySection("2. 주문 읽기")
    .split("\n")
    .find((line) => line.includes("CANCEL_REJECTED"));
  expect(refused).toContain("REPLACE_REJECTED");
  expect(refused).toContain("건너뛰고 원주문만 본다");
  const close = recordSection("사용자가 답하면");
  expect(close).toContain('판정하지 않고 "닫음(아직 모름)" 으로 닫는다');
  expect(close).toContain(
    "팔았다거나 주가가 올랐다는 것으로 판정을 정하지 않는다",
  );
});

test("투자 가설 스킬은 예약 작업이 이미 있으면 묻지 않고 새 가설을 목록에 넣게 한다", () => {
  const section = sectionOf("알리기");
  expect(section).toContain("있으면 묻지 않고 새 가설을 목록에 넣는다");
  expect(section).toContain("없으면 평일 아침에 확인일을 볼지 한 번 묻고");
});

test("투자 가설 스킬은 확인일의 판정과 목록을 비서가 직접 하고 답 끝의 ask 로 묻게 하며, 맡은 일의 규칙은 따로 둔다", () => {
  expect(watchTask).toContain("그대로 직접 판정한다");
  expect(watchTask).toContain("도구를 부르지 않고 다른 글 없이 [SILENT]");
  expect(watchSection("알리기")).toContain("답 끝의 `<ask>` 에 한 줄로");
  for (const guide of [watch, record, order, afterBuy]) {
    const [direct, delegated] = guide.split("## 다른 에이전트가 맡긴 일이면\n");
    expect(direct).not.toMatch(/ask_user|agent_report|achieved/);
    expect(delegated).toContain("`achieved` 를 `true` 로 둔다");
  }
});

test("투자 가설 스킬은 판정의 말을 정해 두고 두 거래일의 종가와 등락률을 함께 보이게 한다", () => {
  const section = watchSection("알리기");
  expect(section).toContain("말을 바꾸지 않고 적는다");
  for (const word of ["맞음", "틀림", "더 올랐음", "더 오르지 않음"])
    expect(section).toContain(`"${word}"`);
  expect(section).toContain(
    "두 거래일의 날짜와 종가, 소수 첫째 자리까지의 등락률",
  );
});

test("투자 가설 스킬은 대화에서 확인일 전에 물으면 판정하지 않고, 미국 종목의 날짜를 현지 날짜로 보게 한다", () => {
  const order = watchSection("판정 순서");
  expect(order).toContain("아직 오지 않았으면 판정하지 않는다");
  expect(order).toContain("`task_read` 로 이 가설의 줄을 함께 본다");
  expect(order).toContain("답을 기다린다고 있으면 다시 판정하지 않는다");
  const promise = watchSection("대화에서 알림을 약속할 때");
  for (const rule of [
    "그날 알림이 실제로 갈 때만 약속한다",
    "`ACTIVE`",
    "이미 그러면 `task_update` 를 부르지 않는다",
    "승인된 내 가설인데 줄이 없으면",
    "평일 아침에 확인할지 묻는다",
    "다른 사람의 가설이면 확인일과 조건만 알린다",
  ])
    expect(promise).toContain(rule);
  expect(order).toContain("미국 시장의 날짜는 미국 현지 날짜다");
});

test("투자 가설 스킬은 보고서가 없어 미룬 날짜를 기록할지 묻고, 정한 날짜가 저장된 날짜와 다르면 고치게 한다", () => {
  expect(watchSection("알리기")).toContain(
    "그 날짜를 워크벤치에 기록할지 묻는다",
  );
  expect(watchSection("예약 실행에서")).toContain('"아직 모름(자료 없음)"');
  expect(watchSection("알리기")).toContain(
    "다른 사람의 가설이면 판정과 까닭만 알리고 다시 본다고 하지 않는다",
  );
  expect(recordSection("사용자가 답하면")).toContain(
    '저장된 "다음 확인일" 이 그 날짜와 다르면 날짜를 고치는 제안도 올린다',
  );
});

test("투자 가설 스킬의 예약 지시문은 판정하지 못한 줄도 목록 줄의 표대로 고치게 한다", () => {
  const task = recordSection("예약 작업의 지시문");
  expect(task).toContain(
    '고른 줄은 판정하지 못했어도 모두 watch.md 의 "목록 줄" 대로 새 줄을 정한다',
  );
  expect(task).not.toContain("줄은 고치지 않고");
  const lines = watchSection("목록 줄");
  for (const result of ["읽기 실패", "찾지 못함", "승인 전"])
    expect(lines).toContain(result);
});

test("투자 가설 스킬은 같은 종목의 가설이 여럿이면 내 제안의 결정을 먼저 쓰고, 그래도 여럿이면 묻게 한다", () => {
  const order = watchSection("판정 순서");
  expect(order).toContain("가설이 하나여도 `list_my_proposals` 에서");
  expect(order).toContain("여럿이면 내 것을 먼저 쓰고");
  expect(order).toContain("어느 것인지 묻는다");
});

test("투자 가설 스킬은 판정하기 전에 가설 전문을 읽게 한다", () => {
  const order = watchSection("판정 순서");
  expect(order).toContain("`get_node` 로 가설 전문을 읽는다");
  expect(order).toContain("`get_node` 를 대신하지 못한다");
  expect(order.indexOf("`get_node`")).toBeLessThan(
    order.indexOf("조건마다 공시를 읽는다"),
  );
  for (const name of ["get_market_calendar", "get_candles"]) {
    expect(order).toContain(`\`${name}\``);
    expect(declaredTools[name]?.risk).toBe("READ");
  }
});

test("투자 가설 스킬은 이유의 판정과 시장과 비교한 결과를 따로 적게 한다", () => {
  expect(watch).toContain(
    "이유가 맞았는지와 시장보다 올랐는지는 따로 판정한다",
  );
  const rows = watchSection("알리기").match(
    /^\| (맞음|틀림|아직 모름\([^)]+\)) \|/gm,
  );
  expect(rows).toHaveLength(6);
  expect(watchSection("판정 기준")).toContain(
    "주가가 오른 것은 이유가 맞았다는 근거가 아니고",
  );
});

test("투자 가설 스킬은 공시를 읽었는데 조건에 못 미치면 틀림으로 판정하게 한다", () => {
  const criteria = watchSection("판정 기준");
  expect(criteria).toContain(
    "공시를 읽었는데 확인할 조건에 하나라도 못 미친다",
  );
  // 먼저 맞는 것을 고르므로 틀림이 아직 모름보다 앞에 있어야 한다
  expect(criteria.indexOf("**틀림**")).toBeLessThan(
    criteria.indexOf("**아직 모름**"),
  );
});

test("투자 가설 스킬은 처음 가설을 고치지 않고 기록을 뒤에 더하게 한다", () => {
  expect(recordSection("기록하기")).toContain(
    '"처음 가설" 은 한 글자도 바꾸지 않고, "기록" 은 있던 줄을 두고 뒤에 더한다',
  );
  expect(recordSection("사용자가 답하면")).toContain(
    "이번 판정은 처음 조건으로 끝낸다",
  );
});

test("투자 가설 스킬은 기록에도 체결, 금액, 수량, 보유 여부, 계좌를 적지 않게 한다", () => {
  expect(recordSection("기록하기")).toContain(
    "실제 체결, 금액, 수량, 보유 여부, 계좌를 기록과 제안 까닭(`rationale`)에 적지 않는다",
  );
  expect(recordSection("기록하기")).toContain('닫을 때는 "없음" 을 적는다');
  expect(recordSection("기록하기")).toContain("뺐다는 말은 제안에 적지 않는다");
  expect(recordSection("기록하기")).toContain(
    "앞 차례에 읽었어도 `list_my_proposals`",
  );
});

test("투자 가설 스킬은 예약 실행에서 제안과 할 일을 만들지 않게 한다", () => {
  expect(watchSection("예약 실행에서")).toContain(
    "`submit_proposals` 와 `follow_up_propose` 를 부르지 않는다",
  );
  expect(watchTask).toContain(
    "온톨로지에 기록하는 제안은 올리지 않고 할 일로도 만들지 않는다",
  );
});

test("투자 가설 스킬의 예약 지시문은 조용히 끝나는 답과 목록 고치기를 담고 작업 지시 상한 안에 든다", () => {
  for (const words of [
    "다른 글 없이 [SILENT] 만 답한다",
    "고치기 직전에 task_read 로",
    "고른 줄만 바꿔 받은 base_hash 와 함께 task_update",
    "task_set_state",
  ])
    expect(watchTask).toContain(words);
  // 예약 작업의 지시문은 8000자까지다. 가설이 40개여도 목록이 들어갈 자리를 남긴다
  const line = `- 005930 | 결정 ${"0".repeat(36)} | 답 기다림(2027-04-02 맞음)\n`;
  expect(watchTask.length + line.length * 40).toBeLessThan(8000);
});

test("투자 가설 스킬은 공시 읽기 실패를 보고서가 없는 것과 나눠 다음 평일에 다시 보고 세 번째에 알리게 한다", () => {
  const criteria = watchSection("판정 기준");
  expect(criteria).toContain("새 확인일은 다음 평일이다");
  expect(criteria).toContain("보고서가 없다고 말하지 않는다");
  const lines = watchSection("목록 줄");
  expect(lines).toContain("`<다음 평일>(읽기 실패 <횟수>번)`");
  expect(lines).toContain("`답 기다림(<오늘> 읽기 실패)`");
  expect(lines).toContain("`답 기다림(<오늘> 찾지 못함)`");
});

test("투자 가설 스킬은 기록하지 않은 판정을 날짜를 미뤄도 괄호에 남기고, 주문을 제안하기 전에 그 판정을 보게 한다", () => {
  const lines = watchSection("목록 줄");
  expect(lines).toContain("날짜를 미뤄도 괄호에 남긴다");
  expect(lines).toContain("`2030-05-22(2026-12-01 틀림)`");
  expect(recordSection("사용자가 답하면")).toContain(
    "기록하지 않은 판정은 괄호에 남긴다",
  );
  const order = orderSection("제안할 수 있는지 보기");
  expect(order).toContain("날짜 뒤 괄호에 적힌 판정도 본다");
  expect(order).toContain("확인일이 아직 오지 않았어도 여기서는 판정한다");
});

test("투자 가설 스킬은 대화에서 목록을 고칠 때 지금 지시문을 읽어 그 가설의 줄만 바꾸게 한다", () => {
  const steps = recordSection("대화에서 목록 고치기");
  for (const rule of [
    "그 가설의 줄만 고친다",
    "고치기 직전에 `task_read` 로",
    "목록에는 사용자가 올린 가설만 둔다",
    "글자 그대로 옮긴다",
    "바뀔 것이 없으면 3은 건너뛴다",
    "평일 아침 확인에 동의) 작업이 멈춰 있으면",
    "방금 받은 `base_hash`",
    '`references/watch.md` 의 "목록 줄" 을 따른다',
  ])
    expect(steps).toContain(rule);
  expect(steps).not.toContain("list_my_proposals");
});

test("투자 가설 스킬은 작업을 새로 만들 때 기다리는 고치기 제안을 가설보다 먼저 보고 지난 날짜를 다시 알리지 않게 한다", () => {
  const steps = recordSection("작업 만들기");
  expect(steps.indexOf("`hypothesis:update:<결정 id>`")).toBeGreaterThan(0);
  expect(steps.indexOf("`hypothesis:update:<결정 id>`")).toBeLessThan(
    steps.indexOf('3. 가설의 "다음 확인일"'),
  );
  expect(steps).toContain("`답 기다림(<오늘> 확인 필요)`");
  expect(steps).toContain('`references/watch.md` 의 "목록 줄" 을 따른다');
});

test("투자 가설 스킬은 이미 오른 가설의 적정 가치를 약속하지 않고 계산할지 묻게 한다", () => {
  const section = watchSection("알리기");
  expect(section).toContain("적정 가치를 다시 계산해 볼까요?");
  expect(section).toContain("계산하겠다고 약속하지 않는다");
});

test("투자 가설 스킬의 고치기 키 꼴은 100자를 넘지 않는다", () => {
  const shape =
    record.match(/`(hypothesis:update:[^`]+가운데 하나>)`/)?.[1] ?? "";
  const key = shape
    .replace("<결정 id>", "0".repeat(36))
    .replace("<읽은 revision>", "99999")
    .replace("<기록한 날>", "2027-05-18")
    .replace("<judge, condition, date, close 가운데 하나>", "condition-2");
  expect(key).toMatch(/^hypothesis:update:0+:r99999:2027-05-18:condition-2$/);
  expect(key.length).toBeLessThanOrEqual(100);
});

test("투자 가설 스킬은 사자고 하면 주문 제안 파일을 읽게 하고, 토스증권 스킬도 가설의 종목이면 그 파일을 가리킨다", () => {
  const path = "`references/order.md`";
  expect(sectionOf("하지 않는 것")).toContain(path);
  expect(recordSection("사용자가 답하면")).toContain(path);
  expect(watchSection("알리기")).toContain(path);
  expect(inGuide(guide, "주문")).toContain(path);
});

test("투자 가설 스킬은 맞음이고 조건마다 연 공시가 있을 때만 주문을 제안하게 한다", () => {
  const section = orderSection("제안할 수 있는지 보기");
  expect(section).toContain('이유의 판정이 "맞음" 이고');
  expect(section).toContain("직접 연 공시의 링크와 날짜가 있을 때만 제안한다");
  expect(section).toContain('"틀림" 이나 "아직 모름" 이거나');
  expect(section).toContain(
    "답의 끝에서도 수량, 금액, 주문 방식을 묻거나 알려 달라고 하지 않는다",
  );
});

test("투자 가설 스킬은 오래된 맞음 기록을 쓰지 않고, 기록을 쓸 때는 판정한 날을 보이고 시세를 새로 읽게 한다", () => {
  const section = orderSection("제안할 수 있는지 보기");
  expect(section).toContain('"다음 확인일" 이 오늘이거나 지났다');
  expect(section).toContain("`PENDING` 제안에 더 새로운 판정이 있다");
  expect(section).toContain(
    "`task_read` 로 읽은 이 가설의 줄에 기록보다 새로운 판정이 있다",
  );
  expect(section).toContain("전이면 판정하지 않는다");
  expect(section).toContain("확인일과 확인할 조건을 알리고 제안을 보류한다");
  expect(section).toContain("`references/watch.md` 대로 다시 판정한다");
  expect(section).toContain("답을 기다리는 가설은 다시 판정하지 말라고 해도");
  expect(section).toContain("판정한 날을 보이고");
  expect(section).toContain("새로 읽는다");
  expect(section).toContain(
    "그 판정의 날짜와 결과도 마지막 답의 본문에 적는다",
  );
});

test("투자 가설 스킬은 대화의 판정을 오늘 한 것만 쓰고, 대화에 기록보다 새로운 판정이 있으면 옛 맞음으로 제안하지 않고 다시 판정하게 한다", () => {
  const section = orderSection("제안할 수 있는지 보기");
  expect(section).toContain("이 대화의 판정은 오늘 한 것만 쓴다");
  expect(section).toContain('지난 판정은 "맞음" 이어도 쓰지 않는다');
  expect(section).toContain("이 대화에 기록보다 새로운 판정이 있다");
  expect(section).toContain("대화나 제안, 줄, 괄호에 더 새로운 판정이 있어");
  expect(section).toContain("다시 판정한 결과가 같아도");
  expect(section).toContain("2의 더 새로운 판정을 알린다");
  // 판정한 날이 답에 없으면 다음 날의 대화 요약에도 남지 않아 언제 한 판정인지 모른다
  expect(watchSection("알리기")).toContain("판정한 날(오늘)");
});

test("투자 가설 스킬은 날이 바뀐 제안에 실행을 부탁받으면 새 제안을 먼저 보이고 주문을 준비하지 않게 한다", () => {
  const section = orderSection("실행을 부탁받으면");
  expect(section).toContain("제안을 보인 날이 오늘이 아니면");
  expect(section).toContain(
    "새 제안을 보이고, 그 차례에는 주문을 준비하지 않는다",
  );
});

test("투자 가설 스킬은 내 가설로만 제안하고, 내 것을 찾지 못하면 단정하지 않고 내 것인지 묻게 한다", () => {
  const section = orderSection("제안할 수 있는지 보기");
  expect(section).toContain("다른 사람 것이 함께 있으면 내 것을 쓴다");
  expect(section).toContain("내 것을 찾지 못하면 제안하지 않는다");
  expect(section).toContain("사용자가 올린 제안에서 찾지 못해");
  expect(section).toContain("다른 사람의 가설로 보인다는 말을 빼지 않는다");
  expect(section).toContain("내 것이 맞는지 묻는다");
  expect(section).toContain("다른 사람이 올렸다고 단정할 수 없다");
  expect(section).toContain("사용자가 내 것이라고 하면 그 가설로 2부터");
  expect(section).toContain("사용자의 판단이라고 쓰지 않는다");
  expect(section).toContain("내 가설로 올려 확인할지 묻고");
});

test("투자 가설 스킬은 보류를 처음 알리는 차례에는 수량을 들었어도 주문을 준비하지 않고, 판정과 상관없이 사 달라고 한 부탁만 바로 진행하게 한다", () => {
  const section = orderSection("보류한 뒤 다시 부탁하면");
  const first =
    "보류를 처음 알리는 차례에는 수량과 주문 방식을 이미 말했어도 `prepare_trade` 를 부르지 않는다";
  expect(section).toContain(first);
  expect(section).toContain("맞을 때만 사 달라는 말이라");
  expect(section).toContain(
    "처음부터 판정과 상관없이 부탁한 것만 예외다(아래)",
  );
  expect(section.indexOf(first)).toBeLessThan(
    section.indexOf("보통 주문으로 진행한다"),
  );
  expect(section).toContain("처음부터 판정과 상관없이 사 달라고 분명히");
  expect(section).toContain("판정을 한 문장으로 알리고");
  expect(section).toContain("카드를 띄운 답은 짧게 쓴다");
  expect(section).toContain("맞는지 확인하고 승인해 달라는 말");
});

test("투자 가설 스킬은 보류한 뒤 조건을 말해 다시 부탁하면 보통 주문으로 진행하고, 빠진 조건은 묻게 한다", () => {
  const section = orderSection("보류한 뒤 다시 부탁하면");
  expect(section).toContain("계속 거절하지 않는다");
  expect(section).toContain("권하지 않는다는 말과 까닭을 함께 적는다");
  expect(section).toContain("보통 주문으로 진행한다");
  expect(section).toContain("수량과 주문 방식을 묻는다");
  expect(section).toContain("승인 카드에서 승인해야 나간다");
});

test("투자 가설 스킬의 주문 제안은 근거를 모두 보이고 돈이 걸린 값을 채우거나 권하지 않게 한다", () => {
  const section = orderSection("제안 보이기");
  for (const part of [
    "처음 적은 이유와 조건",
    "판정",
    "시장과 비교",
    "불확실한 점",
  ])
    expect(section).toContain(`**${part}**`);
  expect(section).toContain("검토를 거친 주장이 아니라 사용자의 판단");
  expect(section).toContain(
    "수량, 금액, 주문 방식, 지정가를 채우거나 권하지 않는다",
  );
});

test("투자 가설 스킬은 제안을 보이는 차례에 주문을 준비하지 않고, 주문의 인자와 승인은 토스증권 스킬을 가리킨다", () => {
  expect(orderSection("제안 보이기")).toContain(
    "제안을 보이는 차례에는 `prepare_trade` 를 부르지 않는다",
  );
  expect(orderSection("실행을 부탁받으면")).toContain(
    '`tossinvest` 스킬의 "주문"',
  );
  // 같은 규칙을 두 곳에 두면 한쪽만 고쳐진다
  expect(order).not.toMatch(/create_order|orderType|orderAmount|LIMIT|MARKET/);
});

test("투자 가설 스킬은 식별 정보만 넣는 제한을 조회에만 걸고, 조회와 제안에 돈 정보를 보내지 않으며 제안의 사본을 남기지 않게 한다", () => {
  const section = orderSection("남기지 않는 것");
  expect(section).toContain(
    "워크벤치 조회에는 종목과 가설의 식별 정보만 넣는다",
  );
  expect(section).toContain(
    "수량, 금액, 보유 여부, 계좌, 주문했다는 사실을 넣지 않는다",
  );
  expect(section).toContain("제안은 대화에만 남긴다");
});

test("투자 가설 스킬은 산 뒤의 안내를 하위 파일에 두고, 등록과 주문 제안, 토스증권 스킬이 그 파일을 가리킨다", () => {
  for (const text of [hypothesis, orderSection("주문이 나간 뒤"), guide])
    expect(text).toContain("`references/after-buy.md`");
  expect(sectionOf("하지 않는 것")).toContain(
    "사용자가 연결하자고 한 체결에만 쓴다",
  );
});

test("투자 가설 스킬은 끝난 주문만 체결로 다루고, 상태의 이름이 공식 계약에 있다", () => {
  const section = afterBuySection("2. 주문 읽기");
  const statuses = SCHEMAS.OrderStatus.enum as readonly string[];
  for (const status of [
    "FILLED",
    "CANCELED",
    "REJECTED",
    "REPLACED",
    "PENDING",
    "PARTIAL_FILLED",
  ]) {
    expect(section).toContain(`\`${status}\``);
    expect(statuses).toContain(status);
  }
  expect(section).toContain(
    "체결된 수량이 있어도 기록하거나 연결할지 묻지 않는다",
  );
  expect(section).toContain("체결을 지어내 기록하지 않는다");
  expect(section).toContain("`PENDING`: 다시 묻거나 올리지 않고");
});

test("투자 가설 스킬은 비교를 보이는 차례와 아침 확인에서 쓰지 않고, 연결 제안에 매매 이야기를 적지 않게 한다", () => {
  expect(afterBuySection("3. 비교해 보이고 묻기")).toContain(
    "이 차례에는 `record_trades` 와 `submit_proposals` 를 부르지 않는다",
  );
  expect(afterBuySection("아침 확인에서")).toContain(
    "`record_trades`, `submit_proposals`, `follow_up_propose` 를 부르지 않는다",
  );
  // 하나가 먼저 끝나도 남은 주문을 계속 보고, 이미 물은 체결은 다시 묻지 않는다
  expect(afterBuySection("아침 확인에서")).toContain(
    "살아 있거나 읽지 못한 주문이 하나라도 있음",
  );
  expect(afterBuySection("아침 확인에서")).toContain('"물은 주문" 에 적힌 것');
  expect(afterBuySection("끝나지 않았으면")).toContain(
    "이미 끝난 주문의 번호를 모두 적는다",
  );
  expect(afterBuySection("끝나지 않았으면")).toContain(
    "묻지 않은 채 번호만 적지 않는다",
  );
  const linking = afterBuySection("4. 답을 들은 뒤");
  expect(linking).toContain(
    "수량, 금액, 가격, 샀다거나 팔았다는 말을 적지 않는다",
  );
  expect(linking).toContain("계속 지켜보기를 먼저 권한다");
});

test("투자 가설 스킬은 닫은 가설의 판 체결도 잇고, 주문한 날을 모르면 오늘로 짐작하지 않게 한다", () => {
  const finding = afterBuySection("1. 가설 찾기");
  expect(finding).toContain("판 체결은 닫은 내 가설에도 잇는다");
  expect(finding).toContain("승인 전(`PENDING`)인 가설뿐");
  expect(finding).toContain("승인을 기다리는 내 제안도 한 것으로 본다");
  // 닫자고 했다가 번복하면 옛 닫기 제안이 거절할 때까지 남는다
  expect(finding).toContain('가장 나중 것의 상태가 "닫음"');
  // 번복한 제안을 먼저 승인하면 옛 닫기 제안만 남는다
  expect(finding).toContain("`get_node` 의 `revision` 과 같은 것만 센다");
  expect(afterBuySection("4. 답을 들은 뒤")).toContain(
    "이미 닫은 가설이면** 지켜볼지도 닫을지도 묻지 않고",
  );
  const waiting = afterBuySection("끝나지 않았으면");
  expect(waiting).toContain("오늘로 짐작하지 않는다");
  expect(waiting).not.toContain("모르면 오늘을 적는다");
});

test("투자 가설 스킬은 가설을 닫아도 끝나지 않은 체결 확인이 있으면 목록의 줄을 남기고, 확인이 끝나면 줄을 빼게 한다", () => {
  expect(watch).toContain('줄에 "체결 확인" 칸이 있으면 빼지 않는다');
  expect(watch).toContain('"체결 확인" 칸이 남아 있는 동안에는 `닫힘`');
  expect(afterBuySection("아침 확인에서")).toContain(
    "칸을 지울 때 줄도 함께 뺀다",
  );
});

test("투자 가설 스킬의 연결 키는 id 를 채워도 제안 키의 상한 100자 안에 든다", () => {
  const key = /`(hypothesis:link:[^`]+)`/.exec(afterBuy)?.[1] ?? "";
  const id = "0".repeat(36);
  const filled = key.replace("<결정 id>", id).replace("<첫 체결 id>", id);
  expect(filled).toStartWith("hypothesis:link:0");
  expect(filled).not.toContain("<");
  expect(`${filled}-2`.length).toBeLessThanOrEqual(100);
});

test("투자 가설 스킬의 예약 지시문은 체결 확인 칸을 고르고 그 칸 때문에만 고른 줄은 판정하지 않게 한다", () => {
  expect(watchTask).toContain('"체결 확인" 칸이 있는 줄');
  expect(watchTask).toContain("references/after-buy.md 도 읽고");
  expect(watchTask).toContain("체결도 기록하지 않는다");
  expect(watchSection("목록 줄")).toContain("글자 그대로 옮긴다");
});
