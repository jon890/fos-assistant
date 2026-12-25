// 회귀 실행기가 이 슬롯의 브라우저 중계에 요청 막기를 켜고 끄는 도우미다. 막는 쪽은 docker/request-block.ts 다.
import { spawnSync } from "node:child_process";

import type { BlockReport } from "../docker/request-block.ts";
import { CONTAINER_PREFIX } from "./config.ts";

/** 켜기는 켜진 브라우저마다 22초까지, 끄기는 정상 종료를 10초까지 기다린다. */
const TIMEOUT_MS = 60_000;
/** 중계는 자기 컨테이너 안에서 온 막기 요청만 받는다. */
const ASK = `const [method, body] = process.argv.slice(1);
const answer = await fetch("http://127.0.0.1:" + process.env.PROXY_PORT + "/request-block", { method, body });
const text = await answer.text();
if (!answer.ok) { console.error(answer.status + " " + text); process.exit(1); }
console.log(text);`;

export type ProxyCall = (
  method: "PUT" | "GET" | "DELETE",
  body?: unknown,
) => BlockReport;

export const callRequestBlock: ProxyCall = (method, body) => {
  const { status, stdout, stderr, error } = spawnSync(
    "docker",
    [
      "exec",
      `${CONTAINER_PREFIX}docker-proxy`,
      "node",
      "--input-type=module",
      "-e",
      ASK,
      method,
      ...(body === undefined ? [] : [JSON.stringify(body)]),
    ],
    { encoding: "utf-8", timeout: TIMEOUT_MS },
  );
  if (status !== 0)
    throw new Error(
      `브라우저 중계의 요청 막기를 부르지 못했다(${(error?.message ?? stderr).trim()})`,
    );
  return JSON.parse(stdout) as BlockReport;
};
