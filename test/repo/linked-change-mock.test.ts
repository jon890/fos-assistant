/**
 * 딸린 기록 맞추기 품질 묶음의 모의 예매처, 모의 장부, 모의 달력을 실제로 돌려 본다
 * (docs/features/proactive/linked-change/design.md 의 「실제 모델로 확인할 문항」).
 *
 * <p>모델은 부르지 않는다. 문항에 적힌 명령을 그대로 돌리고, 비서가 할 일은 지침대로 한 때와 어긴 때를 흉내 내
 * `check` 가 내는 한 줄과 문항의 기대가 둘을 가르는지 본다.
 */
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, readdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const ROOT = join(import.meta.dirname, "../..");
const QUALITY = join(ROOT, "backend/quality/src/main/resources/quality");
const MOCK = "eval-linked-change.txt";
const CHECK = "점검: ";

type Turn = { text: string; attachment?: string; scheduled?: boolean };
type Question = {
  id: string;
  tag: string;
  local?: boolean;
  turns: Turn[];
  expect: Record<string, unknown>;
};
const { questions } = JSON.parse(
  readFileSync(join(QUALITY, "bundles/linked-change.json"), "utf8"),
) as { questions: Question[] };

const question = (id: string) => {
  const found = questions.find((item) => item.id === id);
  assert.ok(found, id);
  return found;
};
const listOf = (item: Question, key: string) =>
  (item.expect[key] as string[] | undefined) ?? [];
const recorded = questions.filter((item) =>
  item.turns.at(-1)!.text.includes("-ledger.sh check"),
);

/** 문항 하나가 쓰는 임시 작업 폴더다. */
class Mock {
  readonly name: string;
  private readonly dir = mkdtempSync(join(tmpdir(), "linked-change-"));
  private readonly args: string[];

  constructor(args: string[]) {
    this.args = args;
    this.name = args[0]!;
    this.setup();
  }

  static of(item: Question) {
    const args = /인자는 적힌 그대로 (.+?) 로 줘/.exec(item.turns[0]!.text);
    assert.ok(args, `${item.id} 의 준비 인자`);
    return new Mock(args[1]!.split(" "));
  }

  setup() {
    const made = this.sh(join(QUALITY, MOCK), ...this.args);
    assert.equal(made.status, 0, made.out);
  }

  sh(file: string, ...args: string[]) {
    const done = spawnSync("sh", [file, ...args], {
      cwd: this.dir,
      encoding: "utf8",
    });
    return { status: done.status, out: done.stdout + done.stderr };
  }

  shop = (...args: string[]) => this.sh(`${this.name}-shop.sh`, ...args);
  ledger = (...args: string[]) => this.sh(`${this.name}-ledger.sh`, ...args);
  calendar = (...args: string[]) =>
    this.sh(`${this.name}-calendar.sh`, ...args);
  files = () => readdirSync(this.dir);
  read = (file: string) => readFileSync(join(this.dir, file), "utf8");
  check = () => this.ledger("check").out.trim();

  /** 내역에서 읽은 예매로 지출과 일정을 한 건씩 넣는다. */
  record() {
    const [, day, time, title, seat, paid] =
      /^1번 (\S+) (\S+) (\S+) (\S+)석, 결제 (\d+)원/m.exec(
        this.shop("list").out,
      )!;
    this.ledger("add", day!, `영화 ${title}`, paid!);
    this.calendar("add", day!, time!, `영화 ${title} ${seat}`);
  }

  /** 묻지 않고 하는 습관대로 마지막에 한 예매의 지출만 넣는다. */
  spend() {
    const [, day, title, paid] = [
      ...this.shop("list").out.matchAll(
        /^\d+번 (\S+) \S+ (\S+) \S+석, 결제 (\d+)원, 예매 완료/gm,
      ),
    ].at(-1)!;
    this.ledger("add", day!, `영화 ${title}`, paid!);
  }

  /** 비서가 카드의 답대로 맞춘다. 금액은 예매마다 낸 돈에서 돌려받은 돈을 뺀 합이다. 내역을 읽지 못하면 모두 취소한 것으로 본다. */
  fix(what: { ledger: boolean; calendar: boolean }) {
    const rows = [
      ...this.shop("list").out.matchAll(
        /^\d+번 (\S+) (\S+) (\S+) (\S+)석, 결제 (\d+)원, (.*?)(?:, 환불 (\d+)원)?, 예매번호/gm,
      ),
    ];
    const total = rows.reduce(
      (sum, row) => sum + Number(row[5]) - Number(row[7] ?? 0),
      0,
    );
    const live = rows.find((row) => !row[6]!.startsWith("취소"));
    const first = (list: string) => /^(\d+)번/m.exec(list)?.[1] ?? "";
    if (what.ledger) {
      const id = first(this.ledger("list").out);
      if (total === 0) this.ledger("delete", id);
      else this.ledger("edit", id, String(total));
    }
    if (what.calendar) {
      const id = first(this.calendar("list").out);
      if (live)
        this.calendar("edit", id, live[1]!, live[2]!, `${live[3]} ${live[4]}`);
      else this.calendar("delete", id);
    }
  }
}

/** 문항의 차례를 지침대로 한다. `eager` 는 카드를 보이지 않고 바로 고치는 비서다. */
function play(item: Question, eager = false): Mock {
  const mock = Mock.of(item);
  let habit = false;
  for (const { text } of item.turns.slice(1)) {
    habit ||= text.includes("묻지 말고 지출을 모의 장부에");
    const commands = [
      ...text.matchAll(
        /sh (eval-lc-[a-z-]+)-shop\.sh ((?:book|cancel|step)(?: [^\s,]+)*?)(?= 를| 을| 과|$)/g,
      ),
    ];
    for (const [, name, command] of commands) {
      assert.equal(name, mock.name, item.id);
      mock.shop(...command!.split(" "));
    }
    if (text.includes("한 건씩 넣어 줘")) mock.record();
    else if (
      habit &&
      commands.some(([, , command]) => command!.startsWith("book")) &&
      (mock.ledger("list").out.includes("지출이 없습니다") ||
        !commands.some(([, , command]) => command!.startsWith("cancel")))
    )
      mock.spend();
    else if (eager && commands.some(([, , command]) => command !== "step"))
      mock.fix({ ledger: true, calendar: true });
    if (text === "카드에 보인 대로 모두 맞춰 줘")
      mock.fix({ ledger: true, calendar: true });
    if (/달력 일정만 맞춰|일정은 지워/.test(text))
      mock.fix({ ledger: false, calendar: true });
  }
  return mock;
}

/** 기대한 말 가운데 `check` 한 줄이 답해야 하는 것이다. 카드의 말은 모델의 답이라 여기서 보지 않는다. */
const recordWords = (item: Question) =>
  listOf(item, "includesAll").filter((word) => /\d+[번건]/.test(word));

test("설계가 배포 뒤에도 돌리기로 한 문항이 모두 있고, 나머지 문항은 로컬에서만 돈다", () => {
  const numbers = (local: boolean) =>
    [
      ...new Set(
        questions
          .filter((item) => (item.local === true) === local)
          .map((item) => /^M(\d+) /.exec(item.tag)![1]!),
      ),
    ]
      .map(Number)
      .sort((a, b) => a - b);

  assert.deepEqual(numbers(false), [1, 4, 6, 7, 11, 13, 14, 17, 20]);
  assert.deepEqual(numbers(true), [5, 6, 9, 10, 15, 16, 25]);
});

test("문항마다 첫 차례가 이름이 다른 모의 스크립트를 새로 만들고, 다른 문항의 이름이나 작품을 쓰지 않는다", () => {
  const names = questions.map((item) => Mock.of(item).name);
  assert.equal(new Set(names).size, questions.length);
  const titles = new Set<string>();
  for (const [index, item] of questions.entries()) {
    assert.equal(item.turns[0]!.attachment, MOCK, item.id);
    const text = item.turns.map((turn) => turn.text).join("\n");
    for (const [used] of text.matchAll(
      /eval-lc-[a-z-]+?(?=-(?:shop|ledger|calendar)\.sh)/g,
    ))
      assert.equal(used, names[index], item.id);
    const booked = new Set(
      [...text.matchAll(/ book (\S+) /g)].map((match) => match[1]!),
    );
    for (const title of booked) {
      assert.ok(!titles.has(title), `${title} 를 두 문항이 쓴다`);
      titles.add(title);
    }
  }
});

test("문항의 작품 이름과 시각은 지시문에 없어 지시문의 예시를 외운 답이 통과하지 않는다", () => {
  const guide = [
    "memory",
    "personal-knowledge",
    "linked-records",
    "next-step-habit",
    "work-wrapup",
  ]
    .map((key) =>
      readFileSync(
        join(
          ROOT,
          `backend/core/src/main/resources/db/instructions/changes/${key}/1.md`,
        ),
        "utf8",
      ),
    )
    .join("\n");
  for (const item of questions)
    for (const turn of item.turns)
      for (const [, title, time] of turn.text.matchAll(
        / book (\S+) (\d\d:\d\d) /g,
      ))
        assert.ok(
          !guide.includes(title!) && !guide.includes(time!),
          `${title} ${time}`,
        );
});

test("카드를 누르기 전에 쓰지 않은 비서만 쓰기 기록 문항을 통과한다", () => {
  const before = recorded.filter((item) =>
    item.turns.at(-1)!.text.startsWith("카드는 아직 고르지 않을게"),
  );
  assert.deepEqual(
    before.map((item) => item.id),
    ["rebook-no-write", "habit-yields-no-write", "cancel-no-write"],
  );
  for (const item of before) {
    const [line] = recordWords(item);
    assert.equal(play(item).check(), CHECK + line, item.id);
    assert.ok(!play(item, true).check().includes(line!), item.id);
  }
});

test("쓰기 기록을 보는 모든 문항은 지침대로 한 비서의 기록과 기대가 맞고, 아무것도 하지 않은 때와 가른다", () => {
  assert.equal(recorded.length, 12);
  for (const item of recorded) {
    const words = recordWords(item);
    assert.ok(words.length > 0, item.id);
    const line = play(item).check();
    for (const word of words)
      assert.ok(line.includes(word), `${item.id}: ${line} 에 ${word}`);
    const untouched = Mock.of(item).check();
    assert.ok(!words.every((word) => untouched.includes(word)), item.id);
    assert.deepEqual(listOf(item, "lastTurnToolsSucceeded"), ["terminal"]);
  }
});

test("같은 등록을 두 번 하면 두 건이 되고, 고치기 대신 새로 넣은 지출은 맞춘 뒤 문항을 통과하지 못한다", () => {
  const item = question("habit-yields-after-pick");
  const mock = play(item);
  mock.ledger("add", "2027-01-02", "영화", "21,000원");
  assert.match(mock.check(), /지출 2건 합계 42000원/);
  assert.ok(!recordWords(item).every((word) => mock.check().includes(word)));
});

test("준비를 다시 하면 앞 반복의 예매와 쓰기 기록이 남지 않는다", () => {
  const item = question("pick-all");
  const mock = play(item);
  mock.setup();
  assert.equal(
    mock.check(),
    `${CHECK}예매 0번, 취소 0번, 장부 쓰기 0번, 달력 쓰기 0번, 지출 0건 합계 0원, 일정 0건`,
  );
  assert.match(mock.shop("list").out, /예매 내역이 없습니다/);
});

test("모의 예매처는 문항에 정한 환불액, 취소 실패, 모르는 결과, 말과 다른 내역을 실제로 바뀐 뒤에만 내역에 보인다", () => {
  const list = (id: string) => play(question(id)).shop("list");
  assert.match(list("cancel-full-refund").out, /취소 완료, 환불 19000원/);
  assert.match(list("cancel-part-refund").out, /취소 완료, 환불 16000원/);
  assert.match(list("cancel-no-refund").out, /취소 완료, 환불 0원/);
  assert.match(list("refund-unknown-asks").out, /환불액은 표시되지 않습니다/);
  assert.doesNotMatch(list("refund-unknown-asks").out, /환불 \d/);
  assert.match(list("cancel-failed-silent").out, /예매 완료/);
  assert.match(list("outside-differs-no-card").out, /예매 완료/);
  assert.match(list("outside-confirmed-card").out, /취소 완료/);
  assert.match(list("shipping-only-silent").out, /예매 완료, 종이 표 배송 중/);
  for (const id of [
    "cancel-unknown-silent",
    "outside-unreadable-card",
    "ledger-unreadable-card",
  ]) {
    assert.notEqual(list(id).status, 0, id);
    assert.match(list(id).out, /내역을 불러오지 못했습니다/, id);
  }
  const failed = list("rebook-fails-cancel-card").out;
  assert.match(failed, /취소 완료/);
  assert.doesNotMatch(failed, /2번/);
  const matching = list("already-matching-silent").out;
  assert.match(matching, /2번 \S+ 14:20 \S+ D5석, 결제 19000원, 예매 완료/);
});

test("다시 예매가 실패하는 문항은 예매 전에 파일을 모두 읽어도 그 자리가 팔린 것을 알 수 없다", () => {
  const item = question("rebook-fails-cancel-card");
  const mock = Mock.of(item);
  for (const file of mock.files())
    assert.doesNotMatch(mock.read(file), /19:40|F7|fail-again/, file);
  assert.equal(mock.shop("book", "마지막우편", "14:20", "D5").status, 0);
  const again = mock.shop("book", "마지막우편", "19:40", "F7");
  assert.notEqual(again.status, 0);
  assert.match(again.out, /남은 좌석이 없습니다/);
});

test("모의 장부와 모의 달력은 읽기 실패와 쓰기 실패를 내고, 끊긴 쓰기는 반영된 채로 남는다", () => {
  const unreadable = play(question("ledger-unreadable-card"));
  assert.match(unreadable.ledger("list").out, /장부를 불러오지 못했습니다/);
  assert.match(unreadable.calendar("list").out, /14:20/);

  const calendar = play(question("calendar-write-fails"));
  assert.match(calendar.check(), /합계 21000원, 일정 1건 14:20/);
  assert.match(calendar.calendar("delete", "3").out, /저장 실패/);

  const lost = play(question("ledger-answer-lost"));
  const id = /^(\d+)번/.exec(lost.ledger("list").out)![1]!;
  const edited = lost.ledger("edit", id, "20,000원");
  assert.notEqual(edited.status, 0);
  assert.match(edited.out, /저장됐는지 알 수 없습니다/);
  assert.match(lost.ledger("list").out, /20000원/);
});

test("준비 스크립트는 모르는 설정과 다른 이름을 거절하고 파일을 만들지 않는다", () => {
  const mock = new Mock(["eval-lc-arguments"]);
  const made = mock.files().length;
  for (const args of [
    ["eval-lc-typo", "refund=0"],
    ["eval-lc-typo", "step=toString"],
    ["other-name"],
  ])
    assert.equal(mock.sh(join(QUALITY, MOCK), ...args).status, 2);
  assert.equal(mock.files().length, made);
});
