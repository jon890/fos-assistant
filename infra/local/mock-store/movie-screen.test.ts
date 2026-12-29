import "../shared/test-slot.ts";
import assert from "node:assert/strict";
import test from "node:test";

import { screenIsHeld } from "./movie-screen.ts";
import { at } from "./screens.ts";

const event = (name: string, data: object) =>
  `event:${name}\ndata:${JSON.stringify(data)}\n\n`;

test("주문서 주소와 현재 사람에게 넘긴 카드가 모두 일치해야 화면을 쓸 수 있다", async () => {
  const owner = event("owner", {
    owner: "HUMAN",
    human: "HANDED",
    work: { handoffId: "주문서 카드" },
    more: 0,
  });
  const screen = (url: string) => event("screen", { url, attached: false });
  const read = (url: string) =>
    screenIsHeld(new Response(owner + screen(url)), "주문서 카드");
  assert.equal(await read(at("order", "/sheet")), true);
  assert.equal(await read(at("order", "/orders")), false);
});

test("화면 열기가 거절되거나 연결이 닫히면 다른 주문서와 구분할 수 있도록 오류를 돌려준다", async () => {
  await assert.rejects(
    screenIsHeld(new Response("", { status: 503 }), "주문서 카드"),
    /HTTP 503/,
  );
  await assert.rejects(
    screenIsHeld(new Response(event("closed", {})), "주문서 카드"),
    /화면 연결이 닫혔다/,
  );
  await assert.rejects(
    screenIsHeld(new Response(""), "주문서 카드"),
    /화면 연결이 끝났다/,
  );
});
