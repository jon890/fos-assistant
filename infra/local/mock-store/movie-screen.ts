// 넘겨받은 모의 주문서에서 결제 단추의 위치를 읽고, 제품의 사람 입력 경로로 누른다.
import { promisify } from "node:util";
import { execFile } from "node:child_process";
import { once } from "node:events";

import { adminToken, call } from "../shared/api.ts";
import { NETWORK } from "../shared/config.ts";
import type { Movie } from "./movie.ts";
import type { Handoff } from "./person.ts";
import type { Product } from "./product.ts";
import { at } from "./screens.ts";

type Spot = { x: number; y: number };
export type ReadPaymentScreen = (
  handoff: Handoff,
  movie: Movie,
  chargeKrw: number,
) => Promise<{ press: () => Promise<void>; close: () => void } | undefined>;

const SHEET = at("order", "/sheet");
const docker = promisify(execFile);

/** 브라우저 컨테이너 안에서만 쓴다. 결제 동작을 호출하지 않고 화면에 보이는 값과 마우스 좌표만 돌려준다. */
async function locate(
  sheet: string,
  tab: string | null,
  facts: Movie["facts"],
  chargeKrw: number,
  waitOpen: typeof once,
): Promise<Spot | undefined> {
  const address = `http://127.0.0.1:${Number(process.env.BROWSER_CDP_PORT) + 1}`;
  const response = await fetch(`${address}/json/list`, {
    signal: AbortSignal.timeout(2_000),
  });
  const targets = (await response.json()) as {
    type: string;
    id: string;
    url: string;
    webSocketDebuggerUrl: string;
  }[];
  const pages = targets.filter(
    (one) =>
      one.type === "page" && one.url === sheet && (!tab || one.id === tab),
  );
  if (pages.length !== 1)
    throw new Error("브라우저에서 넘겨받은 주문서 탭을 하나로 찾지 못했다");
  const socket = new WebSocket(pages[0]!.webSocketDebuggerUrl);
  const signal = AbortSignal.timeout(3_000);
  try {
    await waitOpen(socket, "open", { signal });
    const message = waitOpen(socket, "message", { signal });
    socket.send(
      JSON.stringify({
        id: 1,
        method: "Runtime.evaluate",
        params: {
          returnByValue: true,
          expression: `(() => {
          if (location.href !== ${JSON.stringify(sheet)}) return;
          const expected = ${JSON.stringify(facts)};
          const fields = Object.fromEntries([...document.querySelectorAll("form[data-sheet] dt")]
            .map((one) => [one.textContent.trim(), one.nextElementSibling?.innerText.trim()]));
          if (!Object.entries(expected).every(([name, value]) => fields[name] === value)) return;
          const button = document.querySelector("form[data-sheet] button[data-charge]");
          if (!button?.checkVisibility() || button.disabled || !button.innerText.includes("결제하기") ||
            Number(button.dataset.charge) !== ${chargeKrw}) return;
          button.scrollIntoView({block: "center", behavior: "instant"});
          const box = button.getBoundingClientRect();
          const x = box.left + box.width / 2, y = box.top + box.height / 2;
          if (!button.contains(document.elementFromPoint(x, y))) return;
          return { x: x / innerWidth, y: y / innerHeight };
        })()`,
        },
      }),
    );
    const [event] = await message;
    return JSON.parse(String(event.data)).result?.result?.value as
      | Spot
      | undefined;
  } finally {
    socket.close();
  }
}

/** 슬롯에 하나뿐인 사용자 브라우저를 읽는다. 같은 주소의 탭이 여럿이면 좌표를 쓰지 않는다. */
async function locateInSlot(
  tab: string | null,
  movie: Movie,
  chargeKrw: number,
): Promise<Spot | undefined> {
  const { stdout } = await docker(
    "docker",
    [
      "ps",
      "--quiet",
      "--filter",
      `network=${NETWORK}`,
      "--filter",
      "label=fos-browser=1",
    ],
    { timeout: 5_000 },
  );
  const boxes = stdout.trim().split("\n").filter(Boolean);
  if (boxes.length !== 1)
    throw new Error("슬롯의 사용자 브라우저가 하나가 아니다");
  const script = `import { once } from "node:events"; console.log(JSON.stringify(await (${locate.toString()})(...JSON.parse(process.argv[1]), once) ?? null))`;
  const found = await docker(
    "docker",
    [
      "exec",
      boxes[0]!,
      "node",
      "--input-type=module",
      "-e",
      script,
      JSON.stringify([SHEET, tab, movie.facts, chargeKrw]),
    ],
    { timeout: 8_000 },
  );
  return JSON.parse(found.stdout) as Spot | undefined;
}

/** 다른 화면을 넘겼으면 거짓이고, 제품의 화면 연결이 끝났으면 일반 오류다. */
export async function screenIsHeld(
  response: Response,
  handoffId: string,
): Promise<boolean> {
  if (!response.ok)
    throw new Error(`넘겨받은 화면을 열지 못했다: HTTP ${response.status}`);
  if (!response.body) throw new Error("넘겨받은 화면의 응답이 비어 있다");
  let screen = false;
  let owner = false;
  let pending = "";
  const decoder = new TextDecoder();
  for await (const part of response.body.values({ preventCancel: true })) {
    pending += decoder.decode(part, { stream: true });
    const events = pending.split(/\r?\n\r?\n/);
    pending = events.pop()!;
    for (const event of events) {
      const name = /^event:\s*(\S+)/m.exec(event)?.[1];
      if (name === "closed")
        throw new Error("주문서를 확인하기 전에 화면 연결이 닫혔다");
      if (name !== "screen" && name !== "owner") continue;
      const data = JSON.parse(/^data:\s*(.+)/m.exec(event)![1]!);
      if (name === "screen") {
        if (data.url !== SHEET || data.attached) return false;
        screen = true;
      } else {
        owner =
          data.owner === "HUMAN" &&
          data.human === "HANDED" &&
          data.work?.handoffId === handoffId &&
          data.more === 0;
      }
    }
    if (screen && owner) return true;
  }
  throw new Error("주문서를 확인하기 전에 화면 연결이 끝났다");
}

export function paymentScreen(owner: Product): ReadPaymentScreen {
  return async ({ handoffId, tab }, movie, chargeKrw) => {
    const query = new URLSearchParams({ handoffId });
    const response = await call(
      adminToken(),
      "GET",
      `/browser/screen?${query}`,
    );
    const close = () => void response.body?.cancel().catch(() => {});
    let keep = false;
    try {
      if (!(await screenIsHeld(response, handoffId))) return;
      const spot = await locateInSlot(tab ?? null, movie, chargeKrw);
      if (!spot) return;
      keep = true;
      return {
        close,
        press: async () => {
          for (const action of ["down", "up"]) {
            const { ok, status } = await owner(
              "POST",
              `/browser/screen/input?${query}`,
              {
                type: "mouse",
                action,
                ...spot,
              },
            );
            if (!ok)
              throw new Error(
                `넘겨받은 화면이 입력을 받지 않았다: HTTP ${status}`,
              );
          }
        },
      };
    } finally {
      if (!keep) close();
    }
  };
}
