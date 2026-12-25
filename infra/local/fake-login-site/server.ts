// 가짜 로그인 사이트를 HTTPS 로 띄운다. 로그인 카드는 https 화면만 받는다.
// 인증서와 키의 자리는 환경변수로 받고 저장소에 두지 않는다. 띄우는 법은 README.md 에 있다.
import { readFileSync } from "node:fs";
import https from "node:https";

import { control, fresh, respond } from "./site.ts";

const setting = (name: string) => {
  const value = process.env[name];
  if (!value) throw new Error(`${name} 이 비었다`);
  return value;
};

const state = fresh(Date.now());

https
  .createServer(
    {
      cert: readFileSync(setting("FAKE_LOGIN_TLS_CERT")),
      key: readFileSync(setting("FAKE_LOGIN_TLS_KEY")),
    },
    async (request, response) => {
      let body = "";
      for await (const part of request) body += part;
      const path = request.url ?? "/";
      if (path.startsWith("/_control")) {
        const query = new URL(path, "https://fake.invalid").searchParams;
        response.end(JSON.stringify(control(state, query, Date.now())));
        return;
      }
      const session = /(?:^|; )session=([\w-]+)/.exec(
        request.headers.cookie ?? "",
      )?.[1];
      const reply = respond(
        state,
        { method: request.method ?? "GET", path, body, session },
        Date.now(),
      );
      const headers: Record<string, string> = { "cache-control": "no-store" };
      if (reply.type) headers["content-type"] = reply.type;
      if (reply.location) headers.location = reply.location;
      if (reply.session)
        headers["set-cookie"] =
          `session=${reply.session}; Path=/; Secure; HttpOnly`;
      response.writeHead(reply.status, headers).end(reply.body);
    },
  )
  .listen(Number(setting("FAKE_LOGIN_PORT")));
