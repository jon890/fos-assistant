// 저장한 아이디를 낸 뒤 비서와 사람이 한 일에 따라 비밀번호를 넣는지 본다.
// 서명한 원격 화면 입력과 비서의 조작부터 값 넣기까지 실제 서비스 프로세스와 Chromium 으로 돈다. 사이트와 값은 합성이다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:https";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as pause } from "node:timers/promises";
import test, { type TestContext } from "node:test";
import type { ScreenInput } from "../../service/server/protocol.ts";
import { RULES } from "./dialog-desk.ts";
import { LiveBrowser, until } from "../support/live-browser.ts";

const BASE = "https://id.example.org";
const ACCOUNT = "tester@example.test";
const PASSWORD = "synthetic-pw-8xY";
const STYLE =
  "<style>input,button,select{display:block;width:300px;height:40px;margin:10px}</style>";
const idForm = (submitted = "") =>
  `${STYLE}<form method="post" action="/next" onsubmit="${submitted}"><label>아이디<input name="id"></label><button>다음</button></form>`;
const passwordForm = (extra = "") =>
  `${STYLE}${extra}<form method="post" action="/done"><label>비밀번호<input name="pw" type="password"></label><button>다음</button></form>`;
/** 처음 한 번은 내도 화면이 그대로다. */
const stays = idForm("if(!window.n){window.n=1;event.preventDefault()}");
const after = (code: string) =>
  `<script>onload=()=>setTimeout(()=>${code},50)</script>`;

/** 인증서가 있어야 https 화면을 낸다. 테스트마다 만들고 지운다. */
async function site(t: TestContext) {
  const directory = mkdtempSync(join(tmpdir(), "fos-fill-site-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const [key, cert] = ["key", "cert"].map((name) => join(directory, name));
  execFileSync(
    "openssl",
    `req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=id.example.org -keyout ${key} -out ${cert}`.split(
      " ",
    ),
    { stdio: "ignore" },
  );
  const pages = new Map<string, string>();
  const posted: string[] = [];
  const server = createServer(
    { key: readFileSync(key), cert: readFileSync(cert) },
    (request, response) => {
      let body = "";
      request.on("data", (chunk) => (body += chunk));
      request.on("end", () => {
        const path = new URL(request.url!, BASE).pathname;
        if (request.method === "POST") posted.push(path);
        response.writeHead(200, { "content-type": "text/html; charset=utf-8" });
        response.end(pages.get(path) ?? "<p>끝</p>");
      });
    },
  ).listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const { port } = server.address() as AddressInfo;
  const live = await LiveBrowser.start(
    [],
    [
      "--ignore-certificate-errors",
      `--host-resolver-rules=MAP *.example.org 127.0.0.1:${port}`,
    ],
  );
  t.after(() => live.stop());

  const read = () =>
    until(async () => {
      const { result } = await live.call("screen.read", RULES, {
        deadline: 10_000,
      });
      return result?.page && result;
    });
  const find = (label: string) =>
    until(
      async () => {
        const { page, tabId } = await read();
        const element = page.elements.find((each) => each.label === label);
        return element && { page, tabId, element };
      },
      10_000,
      `요소 ${label}`,
    );
  let screen: Awaited<ReturnType<typeof live.screen>>;
  let work = 0;
  const desk = {
    pages,
    posted,
    goes: (path: string) =>
      until(
        async () =>
          (await live.tabs()).some(({ url }) => url === BASE + path) &&
          (await read()),
        10_000,
        "이동 " + path,
      ),
    /** 비서가 화면을 연다. */
    open: async () => {
      const data = { ...RULES, conversation: "101", url: BASE + "/" };
      const { ok } = await live.call("screen.navigate", data, {
        deadline: 10_000,
      });
      assert.ok(ok);
    },
    start: async () => {
      work++;
      posted.length = 0;
      await desk.open();
      screen = await live.screen();
      await until(async () => screen.seen.tabId);
    },
    close: () => screen?.close(),
    asks: () => screen.asks(),
    /** 비서의 조작이다. */
    act: async (label: string, action: string, more: object = {}) => {
      const { element, tabId, page } = await find(label);
      const { ref, kind } = element;
      const answer = await live.call(
        "screen.act",
        {
          ...RULES,
          conversation: "101",
          actId: crypto.randomUUID(),
          tabId,
          documentUrl: page.url,
          document: page.document,
          steps: [
            {
              action,
              effect: action === "click" ? "write" : "approved",
              target: { ref, kind, label, human: false, state: "" },
              ...more,
            },
          ],
        },
        { deadline: 15_000 },
      );
      assert.equal(answer.result?.done, 1, `${label} ${answer.code}`);
    },
    /** 저장한 값 하나를 넣는다. 화면에 보이는 "다음" 으로 낸다. */
    fill: async (secret: "username" | "password", submits = true) => {
      const label = secret === "username" ? "아이디" : "비밀번호";
      const { element, tabId, page } = await find(label);
      const row = ({ ref, kind, label }: typeof element) => ({
        ref,
        kind,
        label,
      });
      const submit = page.elements.find((each) => each.label === "다음")!;
      return live.fill({
        tabId,
        work: String(work),
        site: "example.org",
        document: page.document,
        account: ACCOUNT,
        conversation: "101",
        fields: [{ ...row(element), secret }],
        ...(submits ? { submit: row(submit) } : {}),
        values: { [secret]: secret === "username" ? ACCOUNT : PASSWORD },
      });
    },
    /** 사람의 원격 입력이다. 화면이 바뀌는 사이 버려지면 다시 보낸다. */
    human: async (input: ScreenInput) => {
      await until(
        async () => (await screen.send(input)(5000)) === "done",
        10_000,
        `${input.type} 입력`,
      );
    },
    tap: async (selector: string) => {
      const [x, y] = JSON.parse(
        String(
          await live.evaluate(
            screen.seen.tabId,
            `(()=>{const r=document.querySelector(${JSON.stringify(selector)}).getBoundingClientRect();return JSON.stringify([(r.x+r.width/2)/innerWidth,(r.y+r.height/2)/innerHeight])})()`,
          ),
        ),
      );
      for (const action of ["down", "up"] as const)
        await desk.human({ type: "mouse", action, x, y });
    },
  };
  return desk;
}

type Desk = Awaited<ReturnType<typeof site>>;
interface Case {
  first?: string;
  next?: string;
  /** 아이디를 낸 뒤, 비밀번호를 넣기 전에 하는 일이다. */
  then?: (desk: Desk) => Promise<unknown>;
  /** 아이디를 내도 화면을 옮기지 않는다. */
  stays?: true;
  filled?: true;
}

const terms = `${STYLE}<script>if(sessionStorage.agreed)location.replace('/pw')</script><button onclick="sessionStorage.agreed=1;location.href='/pw'">약관에 동의</button>`;
const agrees = async ({ act, goes }: Desk) => {
  await act("약관에 동의", "click");
  await goes("/pw");
};
const CASES: Record<string, Case> = {
  "원격 화면만 열려 있음": { filled: true },
  "사람이 보기만 함": {
    then: async ({ human }) => {
      await human({ type: "scroll", action: "bottom" });
      await human({ type: "wheel", x: 0.5, y: 0.5, deltaY: 30 });
      await human({ type: "mouse", action: "move", x: 0.5, y: 0.5 });
      await human({ type: "resize", width: 800, height: 600 });
    },
    filled: true,
  },
  "비서가 따로 뜬 약관 화면에서 동의함": { next: terms, then: agrees },
  "약관에 동의한 뒤 비서가 첫 화면부터 다시 넣음": {
    next: terms,
    then: async (desk) => {
      await agrees(desk);
      await desk.open();
      assert.equal(await desk.fill("username"), "submitted");
      await desk.goes("/pw");
    },
    filled: true,
  },
  "비서가 보안문자를 적음": {
    next: passwordForm("<label>보안문자<input name=c></label>"),
    then: ({ act }) => act("보안문자", "type", { text: "ab12" }),
  },
  "비서가 고르기 칸을 고름": {
    next: passwordForm(
      "<select aria-label=지역 name=s><option>가<option>나</select>",
    ),
    then: ({ act }) => act("지역", "select", { option: "나" }),
  },
  "비서가 다른 아이디를 적어 냄": {
    first: stays,
    stays: true,
    then: async ({ act, goes }) => {
      await act("아이디", "type", { text: "someone-else" });
      await act("다음", "click");
      await goes("/next");
    },
  },
  "사람이 뒤로 가 다른 아이디를 냄": {
    then: async ({ human, goes, tap }) => {
      await human({ type: "back" });
      await goes("/");
      await tap("[name=id]");
      await human({ type: "text", text: "someone-else" });
      await tap("button");
      await goes("/next");
    },
  },
  "사람이 옮기지 않은 화면에서 다른 아이디를 냄": {
    first: stays,
    stays: true,
    then: async ({ human, goes, tap }) => {
      await tap("[name=id]");
      await human({ type: "text", text: "x" });
      await tap("button");
      await goes("/next");
    },
  },
  "사람이 붙여 넣기만 함": {
    then: ({ human }) => human({ type: "text", text: "붙여 넣은 글" }),
  },
  "사람이 키만 누름": {
    then: ({ human }) => human({ type: "key", key: "Tab" }),
  },
  "사람이 화면을 누르기만 함": { then: ({ tap }) => tap("body") },
  "사람이 눌렀다 떼기만 함": {
    then: ({ human }) => human({ type: "mouse", action: "up", x: 0.9, y: 0.9 }),
  },
  "사람이 새로 고침": {
    then: async ({ human, goes }) => {
      await human({ type: "reload" });
      await goes("/next");
    },
  },
  "사람이 같은 주소를 다시 엶": {
    then: async ({ human, goes }) => {
      await human({ type: "navigate", url: BASE + "/next" });
      await goes("/next");
    },
  },
  "사람이 확인 창에 답함": {
    next: passwordForm(after("confirm('계속할까요')")),
    then: async ({ asks, human }) => {
      await asks();
      await human({ type: "dialog", action: "accept" });
    },
  },
};

test(
  "저장한 아이디를 낸 뒤 사람이 보기만 했으면 비밀번호를 넣고, 비서나 사람이 화면을 조작했으면 넣지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 240_000, concurrency: 2 },
  async (t) => {
    const left = Object.entries(CASES);
    // 브라우저 둘이 남은 경우를 하나씩 가져간다
    await Promise.all(
      ["첫째 브라우저", "둘째 브라우저"].map((name) =>
        t.test(name, async (t) => {
          const desk = await site(t);
          for (let next = left.shift(); next; next = left.shift()) {
            const [name, each] = next;
            await t.test(name, async () => {
              desk.pages.set("/", each.first ?? idForm());
              desk.pages.set("/next", each.next ?? passwordForm());
              desk.pages.set("/pw", passwordForm());
              await desk.start();
              try {
                assert.equal(await desk.fill("username"), "submitted");
                if (!each.stays && !each.next?.includes("confirm"))
                  await desk.goes("/next");
                await each.then?.(desk);
                assert.equal(
                  await desk.fill("password"),
                  each.filled ? "submitted" : "other_account",
                );
                if (each.filled)
                  await until(async () => desk.posted.includes("/done"));
                else {
                  await pause(150);
                  assert.equal(desk.posted.includes("/done"), false);
                }
              } finally {
                await desk.close();
              }
            });
          }
        }),
      ),
    );
  },
);
