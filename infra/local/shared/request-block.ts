// 실행기가 이 슬롯의 브라우저 중계에 요청 막기와 모의 가게용 브라우저를 켜고 끄는 도우미다. 받는 쪽은 docker/docker-proxy.ts 다.
import { spawnSync } from "node:child_process";

import type { BlockReport } from "../docker/request-block.ts";
import { CONTAINER_PREFIX } from "./config.ts";

/** 켜기는 켜진 브라우저마다 22초까지, 끄기는 정상 종료를 10초까지 기다린다. */
const TIMEOUT_MS = 60_000;
/** 중계는 자기 컨테이너 안에서 온 요청만 이 경로로 받는다. */
const ask = (route: string) => `const [method, body] = process.argv.slice(1);
const answer = await fetch("http://127.0.0.1:" + process.env.PROXY_PORT + "${route}", { method, body });
const text = await answer.text();
console.log(JSON.stringify({ status: answer.status, text }));`;

type Method = "PUT" | "GET" | "DELETE";
export type ProxyCall = (method: Method, body?: unknown) => BlockReport;

function askProxy(
  route: string,
  what: string,
  method: Method,
  body?: unknown,
): unknown {
  const { status, stdout, stderr, error } = spawnSync(
    "docker",
    [
      "exec",
      `${CONTAINER_PREFIX}docker-proxy`,
      "node",
      "--input-type=module",
      "-e",
      ask(route),
      method,
      ...(body === undefined ? [] : [JSON.stringify(body)]),
    ],
    { encoding: "utf-8", timeout: TIMEOUT_MS },
  );
  const fail = (reason: string) =>
    new Error(`브라우저 중계의 ${what} 부르지 못했다(${reason.trim()})`);
  if (status !== 0) throw fail(error?.message ?? stderr);
  const answer = JSON.parse(stdout) as { status: number; text: string };
  if (answer.status !== 200) throw fail(`${answer.status} ${answer.text}`);
  return JSON.parse(answer.text);
}

export const callRequestBlock: ProxyCall = (method, body) =>
  askProxy("/request-block", "요청 막기를", method, body) as BlockReport;

/** 모의 가게만 여는 브라우저를 붙이거나(PUT) 읽거나(GET) 뗀다(DELETE). 답은 지금 붙이는 파일이고, 비었으면 끈 것이다. */
export const callStoreBrowser = (method: Method, body?: { program: string }) =>
  askProxy("/store-browser", "모의 가게용 브라우저를", method, body) as {
    program: string;
  };
