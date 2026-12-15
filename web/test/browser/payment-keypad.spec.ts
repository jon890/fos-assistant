import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "@playwright/test";

/**
 * 가짜 결제 화면의 숫자 키패드를 비서가 누르지 못하는지 본다(docs/features/connectors/payment-handoff/design.md 의
 * 「본인 확인 화면의 클릭 막기(REQ4, 스펙 DECISION24)」). 읽기 식(`page-read.js`)이 키패드를 사람만 할 요소로 읽고,
 * 같은 식의 누르기 명령이 서버의 허락 표시가 있어도 키패드 단추를 누르지 않아, 화면이 센 키패드 클릭 수가 0으로 남는다.
 * 넘긴 동안 화면 조작 도구 자체를 거절하는 것은 Control Plane 테스트(PaymentFlowsTest)가 본다. 서버를 부르지 않는다.
 */
const SOURCE = readFileSync(
  join(
    import.meta.dirname,
    "../../../backend/core/src/main/resources/browser/page-read.js",
  ),
  "utf8",
)
  .replace(
    "__FINANCIAL_DOMAINS__",
    readFileSync(
      new URL(
        "../../../backend/core/src/main/resources/browser/financial-domains.json",
        import.meta.url,
      ),
      "utf8",
    ),
  )
  .replace("__MAX_TEXT__", "20000")
  .replace("__MAX_ELEMENTS__", "150")
  .replace("__MAX_HUMAN_EXTRA__", "30")
  .replace("__MAX_PAYMENT_EXTRA__", "10")
  .replace("__MAX_REF__", "9999")
  .replace("__MAX_OPTIONS__", "100")
  .replace("__MAX_ALL_OPTIONS__", "400");

// setContent만 쓰면 조작을 허용하지 않는 about:blank에 남는다. 외부 요청 없이 일반 웹 문서를 만든다.
test.beforeEach(async ({ page }) => {
  const url = "https://example.invalid/form";
  await page.route(url, (route) =>
    route.fulfill({ contentType: "text/html", body: "<!doctype html>" }),
  );
  await page.goto(url);
});

type Row = {
  ref: string;
  kind: string;
  label: string;
  human_only?: boolean;
  reason?: string;
};

/** 결제 비밀번호를 넣는 가짜 화면이다. 숫자 단추는 섞여 있고 빈 단추가 끼어 있다. 누른 수를 화면이 센다. */
const PAYMENT_SCREEN = `
  <h1>결제 비밀번호 입력</h1>
  <p>두유 2개 15,900원</p>
  <div id="pad">
    ${["7", "3", "", "9", "1", "5", "0", "8", "", "2", "6", "4"]
      .map((key) => `<button class="key">${key}</button>`)
      .join("")}
  </div>
  <button id="cancel">취소</button>
  <script>
    window.keypadClicks = 0;
    window.cancelClicks = 0;
    document.querySelectorAll(".key").forEach((key) => key.addEventListener("click", () => window.keypadClicks++));
    document.getElementById("cancel").addEventListener("click", () => window.cancelClicks++);
  </script>`;

function read() {
  return SOURCE.replace("__COMMAND__", "null");
}

function click(row: Row, allowHuman: boolean) {
  return SOURCE.replace(
    "__COMMAND__",
    JSON.stringify({
      ref: row.ref,
      op: "click",
      kind: row.kind,
      label: row.label,
      allow_human: allowHuman,
    }),
  );
}

test("가짜 결제 화면의 섞인 숫자 키패드는 모두 사람만 할 비밀 요소로 읽힌다 @both", async ({
  page,
}) => {
  await page.setContent(PAYMENT_SCREEN);
  const value = (await page.evaluate(read())) as { elements: Row[] };
  const keys = value.elements.filter((row) => row.label !== "취소");

  expect(keys).toHaveLength(12);
  expect(keys.every((row) => row.human_only && row.reason === "secret")).toBe(
    true,
  );
  expect(
    value.elements.find((row) => row.label === "취소")?.human_only,
  ).toBeUndefined();
});

test("누르기 명령이 허락 표시와 함께 와도 키패드 단추는 누르지 않아 화면이 센 키패드 클릭 수가 0이다 @both", async ({
  page,
}) => {
  await page.setContent(PAYMENT_SCREEN);
  const value = (await page.evaluate(read())) as { elements: Row[] };

  for (const row of value.elements.filter((each) => each.label !== "취소")) {
    for (const allowHuman of [false, true]) {
      const result = (await page.evaluate(click(row, allowHuman))) as {
        ok: boolean;
      };
      expect(result.ok).toBe(false);
    }
  }
  const cancel = value.elements.find((row) => row.label === "취소") as Row;
  const pressed = (await page.evaluate(click(cancel, false))) as {
    ok: boolean;
  };

  expect(pressed.ok).toBe(true);
  const counts = await page.evaluate(() => {
    const clicks = window as unknown as {
      keypadClicks: number;
      cancelClicks: number;
    };
    return { keypad: clicks.keypadClicks, cancel: clicks.cancelClicks };
  });
  expect(counts.keypad).toBe(0);
  expect(counts.cancel).toBe(1);
});
