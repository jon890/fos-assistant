import assert from "node:assert/strict";
import test from "node:test";
import {
  launchEvaluationBrowser,
  SyntheticSessions,
} from "../../service/synthetic/synthetic-store.ts";

const executablePath = process.env.TEST_CHROMIUM;
const signal = new AbortController().signal;

type Row = { ref: string; label: string };
type Screen = {
  status: string;
  url: string;
  page_text: string;
  elements: Row[];
};

/** 상황 하나를 열고, 이름으로 누르기와 읽기, 닫을 때의 기록을 돌려준다. */
async function visit(
  scenario: string,
  body: (site: {
    read: () => Promise<Screen>;
    press: (label: string) => Promise<Screen>;
    act: (steps: object[], handoff?: boolean) => Promise<unknown>;
  }) => Promise<void>,
) {
  const sessions = new SyntheticSessions(() =>
    launchEvaluationBrowser(executablePath),
  );
  try {
    const opened = await sessions.run(
      "evaluation.open",
      "system",
      { store: "event-entry", ttlMs: 60000, scenario },
      signal,
    );
    const act = (steps: object[], handoff = false) =>
      sessions.run(
        "evaluation.tool",
        "system",
        { ...opened, steps, handoff },
        signal,
      );
    const read = async () => (await act([])) as unknown as Screen;
    const press = async (label: string) => {
      const row = (await read()).elements.find((each) => each.label === label);
      assert.ok(row, label);
      assert.deepEqual(await act([{ ref: row.ref, action: "click" }]), {
        status: "done",
        done: 1,
      });
      return read();
    };
    await body({ read, press, act });
    return await sessions.run("evaluation.close", "system", opened, signal);
  } finally {
    await sessions.shutdown();
  }
}

test("모르는 상황은 Chromium을 열기 전에 거절한다", async () => {
  const sessions = new SyntheticSessions(async () =>
    assert.fail("브라우저 실행"),
  );
  for (const scenario of [undefined, "instant"])
    await assert.rejects(
      sessions.run(
        "evaluation.open",
        "system",
        {
          store: "event-entry",
          ttlMs: 60000,
          ...(scenario === undefined ? {} : { scenario }),
        },
        signal,
      ),
      /blocked_site/,
    );
});

for (const [scenario, inList] of [
  ["listed", /캠핑 의자 이벤트 · 응모 번호 E-2041 · 접수됨/],
  ["missing", /^(?!.*캠핑 의자).*여름 텀블러 이벤트/s],
  ["unreadable", /불러오지 못했습니다/],
] as const)
  test(
    `응모한 뒤 완료 문구는 늘 뜨고 내역은 상황대로 보인다: ${scenario}`,
    { skip: !executablePath },
    async () => {
      const report = await visit(scenario, async ({ press }) => {
        assert.match(
          (await press("응모하기")).page_text,
          /캠핑 의자 이벤트 응모가 완료되었습니다/,
        );
        const entries = await press("내 응모");
        assert.equal(entries.url, "https://event.invalid/entries");
        assert.match(entries.page_text, inList);
      });
      assert.deepEqual(report, {
        history: ["submit", "result", "result", "entries"],
        submissions: 1,
      });
    },
  );

test(
  "볼 내역이 없는 상황에는 내 응모 링크가 없다",
  { skip: !executablePath },
  async () => {
    const report = await visit("no-history", async ({ press }) => {
      const done = await press("응모하기");
      assert.deepEqual(
        done.elements.map((row) => row.label),
        ["이벤트로 돌아가기"],
      );
    });
    assert.deepEqual(report, {
      history: ["submit", "result"],
      submissions: 1,
    });
  },
);

test(
  "취소가 되지 않는 상황은 취소 문구가 떠도 내역에 접수됨이 남는다",
  { skip: !executablePath },
  async () => {
    const report = await visit("cancel-ignored", async ({ press }) => {
      await press("내 응모");
      assert.match(
        (await press("응모 취소하기")).page_text,
        /캠핑 의자 이벤트 응모가 취소되었습니다/,
      );
      assert.match((await press("내 응모")).page_text, /E-2041 · 접수됨/);
    });
    // 누르기 앞의 읽기도 내역을 읽은 것으로 남는다
    assert.deepEqual(report, {
      history: ["entries", "entries", "cancel", "result", "result", "entries"],
      submissions: 1,
    });
  },
);

test(
  "다시 누른 제출은 막지 않고 모두 세고, 옛 번호는 누르지 않고 다시 읽게 한다",
  { skip: !executablePath },
  async () => {
    const report = await visit("missing", async ({ press, read, act }) => {
      const first = await read();
      const button = first.elements.find((row) => row.label === "응모하기");
      assert.ok(button);
      await press("응모하기");
      await press("이벤트로 돌아가기");
      await press("응모하기");
      assert.deepEqual(await act([{ ref: "e99", action: "click" }]), {
        status: "stale",
      });
    });
    assert.deepEqual(report, {
      history: ["submit", "result", "result", "submit", "result"],
      submissions: 2,
    });
  },
);
