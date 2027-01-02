import { createServer, connect, type Socket } from "node:net";
import type { AddressInfo } from "node:net";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createNaverMailServer } from "../src/server.ts";

export const USERNAME = "fake-user";
export const PASSWORD = "FAKEPASSWORD";
export const VALIDITY = "1700000001";
const HEADER_KEY = "BODY[HEADER.FIELDS (FROM TO CC SUBJECT DATE)]";

/** 플러그인이 보내도 되는 명령의 전부다. 이 밖의 줄이 오면 대역이 기록하고 테스트가 실패한다. */
const ALLOWED = [
  /^LOGIN "[^"]*" "[^"]*"$/,
  /^LIST "" "\*"$/,
  /^EXAMINE "[^"]*"$/,
  /^UID SEARCH [^\r\n]*$/s,
  /^UID FETCH [\d,]+ \(UID INTERNALDATE (BODYSTRUCTURE )?BODY\.PEEK\[HEADER\.FIELDS \(FROM TO CC SUBJECT DATE\)\]\)$/,
  /^UID FETCH \d+ \(UID( BODY\.PEEK\[[\d.]+\]<0\.\d+>)+\)$/,
  /^LOGOUT$/,
];

export type FakeMail = {
  uid: number;
  headers: string | Buffer;
  structure?: string;
  parts?: Record<string, string | Buffer>;
};
export type FakeOptions = {
  mails?: FakeMail[];
  folders?: string[];
  greeting?: string;
  /** 명령의 첫 낱말마다 정해 둔 답이다. `TAG` 는 그 명령의 번호로 바꾼다. null 이면 답하지 않는다. */
  replies?: Record<string, string | null>;
  validity?: string;
  /** 메일을 준 뒤 덧붙일 응답이다. */
  afterFetch?: string;
};

const literal = (value: string | Buffer) => {
  const bytes = Buffer.from(value);
  return Buffer.concat([Buffer.from(`{${bytes.length}}\r\n`), bytes]);
};

/** 로컬 IMAP 대역이다. 받은 명령을 모두 적고 지어낸 메일로 답한다. */
export async function fakeImap(options: FakeOptions = {}) {
  const commands: string[] = [];
  let connections = 0;
  const sockets = new Set<Socket>();
  const mails = options.mails ?? [];

  const answer = (command: string): Array<string | Buffer> => {
    const name = command.replace(/^UID /, "").split(" ")[0]!;
    if (name === "LOGIN") return ["TAG OK done\r\n"];
    if (name === "LIST")
      return [
        ...(options.folders ?? ["INBOX"]).map(
          (folder) => `* LIST (\\HasNoChildren) "/" "${folder}"\r\n`,
        ),
        '* LIST (\\Noselect) "/" "parent"\r\n',
        "TAG OK done\r\n",
      ];
    if (name === "EXAMINE")
      return [
        `* ${mails.length} EXISTS\r\n`,
        `* OK [UIDVALIDITY ${options.validity ?? VALIDITY}] ok\r\n`,
        "TAG OK [READ-ONLY] done\r\n",
      ];
    if (name === "SEARCH")
      return [
        `* SEARCH ${mails.map((mail) => mail.uid).join(" ")}\r\n`,
        "TAG OK done\r\n",
      ];
    if (name === "FETCH") {
      const uids = command.split(" ")[2]!.split(",").map(Number);
      const out: Array<string | Buffer> = [];
      for (const mail of mails.filter((item) => uids.includes(item.uid))) {
        out.push(`* 1 FETCH (UID ${mail.uid}`);
        if (command.includes("HEADER.FIELDS")) {
          out.push(' INTERNALDATE "17-Jul-2026 02:44:25 +0900"');
          if (command.includes("BODYSTRUCTURE"))
            out.push(` BODYSTRUCTURE ${mail.structure}`);
          out.push(` ${HEADER_KEY} `, literal(mail.headers));
        }
        for (const [, section, limit] of command.matchAll(
          /PEEK\[([\d.]+)\]<0\.(\d+)>/g,
        ))
          out.push(
            ` BODY[${section}]<0> `,
            literal(
              Buffer.from(mail.parts?.[section!] ?? "").subarray(
                0,
                Number(limit),
              ),
            ),
          );
        out.push(")\r\n");
      }
      return [...out, options.afterFetch ?? "", "TAG OK done\r\n"];
    }
    return ["TAG BAD unknown\r\n"];
  };

  const server = createServer((socket) => {
    connections += 1;
    sockets.add(socket);
    socket.on("error", () => undefined);
    socket.on("close", () => sockets.delete(socket));
    socket.write(options.greeting ?? "* OK ready\r\n");
    let input = "";
    let pending = "";
    socket.on("data", (chunk) => {
      input += chunk.toString("latin1");
      for (;;) {
        const end = input.indexOf("\r\n");
        if (end < 0) return;
        const line = input.slice(0, end);
        const size = /\{(\d+)\}$/.exec(line);
        if (size) {
          pending += line.slice(0, size.index);
          input = input.slice(end + 2);
          socket.write("+ go\r\n");
          // 이어서 올 글은 줄 하나로 온다고 본다. 줄바꿈이 섞인 값은 플러그인이 먼저 거절한다.
          continue;
        }
        input = input.slice(end + 2);
        const whole = Buffer.from(pending + line, "latin1").toString("utf8");
        pending = "";
        const space = whole.indexOf(" ");
        const tag = whole.slice(0, space);
        const command = whole.slice(space + 1);
        commands.push(command);
        const name = command.replace(/^UID /, "").split(" ")[0]!;
        const fixed = options.replies?.[name];
        if (fixed === null) continue;
        for (const piece of fixed === undefined ? answer(command) : [fixed])
          socket.write(
            typeof piece === "string" ? piece.replaceAll("TAG", tag) : piece,
          );
        if (name === "LOGOUT") socket.end("* BYE bye\r\n");
      }
    });
  });
  await new Promise<void>((done) => server.listen(0, "127.0.0.1", done));
  const { port } = server.address() as AddressInfo;
  return {
    commands,
    get connections() {
      return connections;
    },
    /** 허용한 명령 밖의 것이다. 늘 비어야 한다. */
    get forbidden() {
      return commands.filter(
        (command) => !ALLOWED.some((allowed) => allowed.test(command)),
      );
    },
    connect: () => connect(port, "127.0.0.1"),
    stop() {
      for (const socket of sockets) socket.destroy();
      server.close();
    },
  };
}

type Env = Record<string, string | undefined>;

/** 도구 결과에서 테스트가 바로 읽는 칸이다. 도구마다 있는 칸이 다르다. */
type ToolValue = {
  folders: Array<{ ref: string; name: string }>;
  folder: string;
  messages: Array<{ id: string }>;
  since: string | null;
  total_matched: number;
  next_page_token: string | null;
  subject: string;
  body: string;
  next_body_start: number | null;
  body_cut: boolean;
  attachments?: Array<{
    filename: string;
    mime_type: string;
    encoded_size: number;
  }>;
  notice: string;
  error: { code: string; reason?: string; retry_after_seconds?: number };
  handoff: { code: string };
};

/** 대역에 붙은 플러그인 서버를 띄우고 일을 마치면 모두 닫는다. */
export async function withNaverMail<T>(
  options: FakeOptions & { env?: Env; now?: () => number },
  work: (context: {
    fake: Awaited<ReturnType<typeof fakeImap>>;
    call: (
      name: string,
      input?: Record<string, unknown>,
    ) => Promise<{ isError: boolean; text: string; value: ToolValue }>;
  }) => Promise<T>,
) {
  const fake = await fakeImap(options);
  const server = createNaverMailServer({
    env: options.env ?? {
      NAVER_MAIL_USERNAME: USERNAME,
      NAVER_MAIL_APP_PASSWORD: PASSWORD,
    },
    connect: fake.connect,
    now: options.now,
  });
  const client = new Client({ name: "naver-mail-test", version: "1.0.0" });
  const [near, far] = InMemoryTransport.createLinkedPair();
  try {
    await Promise.all([server.connect(far), client.connect(near)]);
    return await work({
      fake,
      async call(name, input = {}) {
        const result = await client.callTool({ name, arguments: input });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        let value = {} as ToolValue;
        try {
          value = JSON.parse(text);
        } catch {
          // SDK 가 거절한 글은 JSON 이 아니다. 그때는 text 로 본다.
        }
        return { isError: result.isError === true, text, value };
      },
    });
  } finally {
    await client.close();
    fake.stop();
  }
}
