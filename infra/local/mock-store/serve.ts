// 실행기가 컨테이너 안에서 돌리는 가게다. 화면만 컨테이너 망에 열고, 조종은 표준 입력으로 받은 줄을 안쪽 입구에 넘긴다.
// 실행기가 어떻게 끝나도 표준 입력이 닫히므로 가게도 함께 꺼진다.
import { hostname, networkInterfaces } from "node:os";
import { createInterface } from "node:readline";

import { readData } from "./data.ts";
import { MockStore, type Certificate } from "./server.ts";

/** 실행기가 첫 줄로 보내는 값이다. 인증서의 열쇠를 인자나 파일로 남기지 않으려고 표준 입력으로 받는다. */
export type Opening = { situation: string; own: Certificate };
/** 가게가 첫 줄로 답하는 값이다. `host` 는 컨테이너의 번호다. */
export type Opened = {
  host: string;
  address: string;
  port: number;
  controlPort: number;
};
export type Ask = { method: "GET" | "POST"; path: string; body?: unknown };
/** `now` 는 답한 때의 가게 시각이다. 실행기가 Control Plane 의 시각과 비교한다. */
export type Answer = { ok: boolean; body: unknown; now: number };

const say = (value: Opened | Answer) =>
  process.stdout.write(`${JSON.stringify(value)}\n`);

const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]();
const first = await lines.next();
if (!first.done) {
  const { situation, own } = JSON.parse(first.value) as Opening;
  const store = await MockStore.start(readData().data, situation, {
    address: "0.0.0.0",
    own,
  });
  const outside = Object.values(networkInterfaces())
    .flatMap((all) => all ?? [])
    .find((one) => one.family === "IPv4" && !one.internal);
  say({
    host: hostname(),
    address: outside?.address ?? "127.0.0.1",
    port: store.port,
    controlPort: store.controlPort,
  });
  for await (const line of lines) {
    const { method, path, body } = JSON.parse(line) as Ask;
    const answer = await fetch(`http://127.0.0.1:${store.controlPort}${path}`, {
      method,
      headers: { "content-type": "application/json" },
      body: method === "GET" ? undefined : JSON.stringify(body ?? {}),
    });
    say({ ok: answer.ok, body: await answer.json(), now: Date.now() });
  }
  store.stop();
}
