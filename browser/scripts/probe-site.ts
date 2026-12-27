// 이미지 검사의 브라우저가 여는 합성 사이트다.

import { randomBytes } from "node:crypto";
import { QUIET, docker, envArgs } from "./probe-docker.ts";
import type { Stage } from "./probe-stage.ts";

// 서로 다른 사이트의 탭을 만들 작은 웹 서버다. 호스트 이름마다 다른 사이트가 된다. /set-cookie 는 합성 쿠키를 남긴다.
// /entry- 로 시작하는 주소는 여는 항목 검사(tests/image/entry-image.mjs)가 쓴다. 받은 주소를 기억해 끊은 이동의 요청이 오지 않았는지 보게 한다.
const WEB = String.raw`
const entrySeen = [];
require("http").createServer((request, response) => {
  if (request.url === "/entry-seen") {
    response.writeHead(200, { "content-type": "application/json" });
    return response.end(JSON.stringify(entrySeen));
  }
  if (request.url.startsWith("/entry-")) entrySeen.push(request.url);
  if (request.url === "/entry-hop") {
    response.writeHead(302, { location: "/entry-oauth?client_id=probe&response_type=code" });
    return response.end();
  }
  if (request.url === "/entry-slow") {
    return void setTimeout(() => {
      response.writeHead(302, { location: "http://site2.test:8080/entry-far" });
      response.end();
    }, 1500);
  }
  if (["/probe-before.txt", "/probe-after.txt"].includes(request.url)) {
    response.writeHead(200, { "content-type": "text/plain", "content-disposition": "attachment; filename=" + request.url.slice(1) });
    return response.end("probe-download");
  }
  const headers = { "content-type": "text/html" };
  if (request.url === "/set-cookie") headers["set-cookie"] = "probe_cookie=" + process.env.PROBE_COOKIE + "; Max-Age=86400; Path=/";
  response.writeHead(200, headers);
  response.end("<!doctype html><title>probe " + (request.headers.host || "") + "</title><p>probe</p>");
}).listen(8080, "0.0.0.0");
`;

// 문서 읽기 검사의 첫 응답과 뒤따르는 요청을 구분한다. TLS 인증서는 이 검사에서만 신뢰한다.
const SECURE_WEB = String.raw`
const fs = require("node:fs");
const credentials = JSON.parse(fs.readFileSync("/tmp/probe-server.json", "utf8"));
fs.unlinkSync("/tmp/probe-server.json");
let followed = 0;
let displayIcons = 0;
let displayFrames = 0;
require("node:https").createServer(credentials, (request, response) => {
  if (request.url === "/site-display") {
    response.setHeader("content-type", "text/html; charset=utf-8");
    return response.end('<!doctype html><head><title>probe-display-title</title><meta property="og:site_name" content="probe-display-name"><link rel="icon" href="/display-icon" media="not all"></head><body><iframe src="/display-frame"></iframe><input type="password"></body>');
  }
  if (request.url === "/display-count") {
    response.setHeader("content-type", "application/json");
    return response.end(JSON.stringify({ icons: displayIcons, frames: displayFrames }));
  }
  if (request.url === "/display-icon") {
    displayIcons++;
    response.writeHead(204);
    return response.end();
  }
  if (request.url === "/display-frame") {
    displayFrames++;
    response.setHeader("content-type", "text/html; charset=utf-8");
    return response.end('<title>probe-display-child</title><meta property="og:site_name" content="probe-display-child">');
  }
  if (request.url === "/delayed") return;
  if (request.url === "/redirect") {
    response.writeHead(302, { location: "/followed" });
    return response.end();
  }
  if (request.url === "/followed") followed++;
  response.setHeader("content-type", "text/html");
  response.end(request.url === "/oversize" ? "x".repeat(2_000_001) : request.url === "/largest" ? "x".repeat(2_000_000) : "probe-private-html:" + followed);
}).listen(443);
`;

// 웹 서버가 받는 포트다. 이미지 사용자로 돌아 1024 아래 포트를 쓰지 않는다.
const WEB_PORT = 8080;

/** 서로 다른 사이트의 주소를 만든다. .test 는 공개 접미사 목록에 없어 호스트 이름마다 다른 사이트다. 첫 주소가 합성 쿠키를 남긴다. */
export function siteUrls(count: number): string[] {
  return Array.from(
    { length: count },
    (_, index) =>
      `http://site${index + 1}.test:${WEB_PORT}/${index === 0 ? "set-cookie" : ""}`,
  );
}

export function siteHosts(count: number): string[] {
  return Array.from({ length: count }, (_, index) => `site${index + 1}.test`);
}

/** 합성 페이지를 여는 사이트의 첫 화면이다. */
export const SITE_URL = new URL("/", siteUrls(1)[0]).href;
/** 동작 기록에 남아야 하는 사이트 이름이다. */
export const SITE_HOST = new URL(SITE_URL).hostname;

/** 서로 다른 사이트 count 개로 답하는 웹 서버를 띄운다. */
export function startSite(stage: Stage, count: number): void {
  const web = docker([
    "run",
    "-d",
    ...QUIET,
    "--network",
    stage.network,
    "--ip",
    stage.addresses.web,
    ...siteHosts(count).flatMap((host) => ["--network-alias", host]),
    ...envArgs({ PROBE_COOKIE: randomBytes(8).toString("hex") }),
    "--cap-drop",
    "ALL",
    "--security-opt",
    "no-new-privileges",
    "--entrypoint",
    "node",
    stage.image,
    "-e",
    WEB,
  ]);
  stage.track(web);
  docker(
    [
      "exec",
      "-i",
      web,
      "node",
      "-e",
      "require('fs').writeFileSync('/tmp/probe-server.json',require('fs').readFileSync(0),{mode:0o600})",
    ],
    { input: stage.tlsCredentials },
  );
  docker(["exec", "-d", web, "node", "-e", SECURE_WEB]);
}
