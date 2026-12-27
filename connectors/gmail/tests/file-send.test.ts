import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { describe, expect, test } from "bun:test";
import { join } from "node:path";
import manifest from "../assistant.json";
import { FILE_SEND_MAX_BYTES } from "../src/constants.ts";
import { createGmailServer } from "../src/server.ts";
import {
  FakeGoogle,
  accessToken,
  credentials,
  expectFailure,
  tool,
  withMcp,
} from "./support.ts";

const SEND = "/upload/messages/send";
const pdf = new TextEncoder().encode("%PDF-1.4 합성 증명서 ".repeat(40));
const input = {
  name: "회원 확인서 (1).pdf",
  type: "application/pdf",
  content_base64: pdf.toBase64(),
  address: "me@example.com",
};

function setup(profile: unknown = { emailAddress: "me@example.com" }) {
  const fake = new FakeGoogle();
  fake.on("POST", "/token", { access_token: accessToken, expires_in: 3599 });
  fake.on("GET", "/gmail/profile", profile);
  fake.on("POST", SEND, { id: "sent-1", threadId: "t1" });
  const server = createGmailServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/gmail`,
    uploadBase: `${fake.url}/upload`,
    env: credentials,
  });
  return { fake, server };
}

describe("내 Gmail 로 파일 보내기", () => {
  test("받는 사람은 연결한 계정의 주소뿐이고 첨부가 원본 그대로 간다", async () => {
    const { fake, server } = setup();
    try {
      await withMcp(server, async (client) => {
        // 받는 사람 칸을 억지로 넣어도 쓰지 않는다
        const sent = await tool(client, "send_file_to_self", {
          ...input,
          to: "other@example.com",
        });
        expect(sent.body).toEqual({ id: "sent-1", email: "me@example.com" });
      });
      const [request] = fake.seen("POST", SEND);
      expect(request!.query.get("uploadType")).toBe("media");
      expect(request!.headers.get("content-type")).toBe("message/rfc822");
      const mail = request!.body;
      expect(mail.match(/^To: .*$/gm)).toEqual(["To: me@example.com"]);
      expect(mail).not.toMatch(/^(?:Cc|Bcc):/m);
      expect(mail).not.toContain("other@example.com");
      expect(mail).toContain(
        `filename*=UTF-8''${encodeURIComponent("회원 확인서 ")}%281%29.pdf`,
      );
      const attached = mail.split("Content-Disposition: attachment")[1]!;
      const encoded = attached.split("\r\n\r\n")[1]!.split("\r\n--")[0]!;
      expect(encoded.split("\r\n").every((line) => line.length <= 76)).toBe(
        true,
      );
      expect(Uint8Array.fromBase64(encoded.replaceAll("\r\n", ""))).toEqual(
        pdf,
      );
    } finally {
      fake.stop();
    }
  });

  test.each([
    { name: "" },
    { type: "application/pdf\r\nX: y" },
    { address: "" },
    { content_base64: "" },
    { content_base64: "%%%" },
    {
      content_base64: "A".repeat(Math.ceil((FILE_SEND_MAX_BYTES + 3) / 3) * 4),
    },
  ])(
    "이름, 형식, 내용이 틀리거나 크기를 넘으면 Gmail 을 부르지 않는다",
    async (change) => {
      const { fake, server } = setup();
      try {
        await withMcp(server, (client) =>
          expectFailure(client, "GMAIL_INVALID_INPUT", "send_file_to_self", {
            ...input,
            ...change,
          }),
        );
        expect(fake.requests).toHaveLength(0);
      } finally {
        fake.stop();
      }
    },
  );

  test.each([
    {
      scenario: "200자 제목에 확장자가 붙은 이름은 확장자를 남기고 줄인다",
      name: `${"가".repeat(200)}.pdf`,
      sent: `${"가".repeat(196)}.pdf`,
    },
    {
      scenario: "결합 이모지의 보이지 않는 이음 글자는 지운다",
      name: "가족 👨\u200d👩\u200d👧 사진.pdf",
      sent: "가족 👨👩👧 사진.pdf",
    },
    {
      scenario: "줄바꿈은 빈칸으로 바꿔 머리글을 더하지 못한다",
      name: "a.pdf\r\nBcc: other@example.com",
      sent: "a.pdf Bcc: other@example.com",
    },
    {
      scenario: "글의 방향을 뒤집는 글자는 지운다",
      name: "a\u202efdp.exe",
      sent: "afdp.exe",
    },
    {
      scenario: "상한에 걸친 이모지는 반쪽을 남기지 않고 통째로 뺀다",
      name: `${"가".repeat(195)}👍🏽${"나".repeat(9)}.pdf`,
      sent: `${"가".repeat(195)}.pdf`,
    },
    {
      scenario: "상한에 걸친 풀어 쓴 한글은 반쪽을 남기지 않고 통째로 뺀다",
      name: `${"가".repeat(195)}${"각".normalize("NFD")}.pdf`,
      sent: `${"가".repeat(195)}.pdf`,
    },
    {
      scenario: "짝을 잃은 반쪽 글자는 지운다",
      name: "증명서\ud83d.pdf",
      sent: "증명서.pdf",
    },
    {
      scenario: "보이는 글자가 없으면 기본 이름을 쓴다",
      name: "\u200d\u200b.pdf",
      sent: "파일.pdf",
    },
  ])("파일 이름 다듬기: $scenario", async ({ name, sent }) => {
    const { fake, server } = setup();
    try {
      await withMcp(server, async (client) => {
        const result = await tool(client, "send_file_to_self", {
          ...input,
          name,
        });
        expect(result.body).toEqual({ id: "sent-1", email: "me@example.com" });
      });
      const mail = fake.seen("POST", SEND)[0]!.body;
      expect(mail.match(/^To: .*$/gm)).toEqual(["To: me@example.com"]);
      expect(mail).not.toMatch(/^(?:Cc|Bcc):/m);
      const encoded = mail.match(/filename\*=UTF-8''(.*)\r\n/)![1]!;
      expect(decodeURIComponent(encoded)).toBe(sent);
      // 제목도 같은 이름이다
      const subject = mail.match(/^Subject: (.*(?:\r\n .*)*)/m)![1]!;
      expect(
        subject.startsWith("=?")
          ? new TextDecoder().decode(
              Uint8Array.from(
                Array.from(
                  subject.matchAll(/=\?UTF-8\?B\?([^?]*)\?=/g),
                ).flatMap(([, word]) =>
                  Array.from(Uint8Array.fromBase64(word!)),
                ),
              ),
            )
          : subject,
      ).toBe(sent);
    } finally {
      fake.stop();
    }
  });

  test("연결한 계정의 주소를 알 수 없으면 보내지 않는다", async () => {
    const { fake, server } = setup({
      emailAddress: "me@example.com, other@example.com",
    });
    try {
      await withMcp(server, (client) =>
        expectFailure(
          client,
          "GMAIL_UNAVAILABLE",
          "send_file_to_self",
          input,
          false,
          false,
        ),
      );
      expect(fake.seen("POST", SEND)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("확인한 뒤 연결한 계정이 바뀌었으면 어느 주소로도 보내지 않는다", async () => {
    const { fake, server } = setup({ emailAddress: "another@example.com" });
    try {
      await withMcp(server, (client) =>
        expectFailure(
          client,
          "GMAIL_ACCOUNT_CHANGED",
          "send_file_to_self",
          input,
        ),
      );
      expect(fake.seen("POST", SEND)).toHaveLength(0);
    } finally {
      fake.stop();
    }
  });

  test("상한 크기의 파일도 실제 프로세스의 표준 입력으로 받아 원본 그대로 보낸다", async () => {
    const { fake } = setup();
    const content = new Uint8Array(FILE_SEND_MAX_BYTES).map(
      (_, index) => (index * 31) % 251,
    );
    const client = new Client({ name: "file-send-test", version: "1.0.0" });
    try {
      await client.connect(
        new StdioClientTransport({
          command: process.execPath,
          args: [
            "--no-env-file",
            join(import.meta.dir, "file-send-driver.ts"),
            fake.url,
          ],
          env: credentials,
          stderr: "ignore",
        }),
      );
      const sent = await tool(client, "send_file_to_self", {
        ...input,
        content_base64: content.toBase64(),
      });
      expect(sent.body).toEqual({ id: "sent-1", email: "me@example.com" });
      const attached = fake
        .seen("POST", SEND)[0]!
        .body.split("Content-Disposition: attachment")[1]!;
      const encoded = attached.split("\r\n\r\n")[1]!.split("\r\n--")[0]!;
      const received = Uint8Array.fromBase64(encoded.replaceAll("\r\n", ""));
      expect(Bun.hash(received)).toBe(Bun.hash(content));
      expect(received.length).toBe(FILE_SEND_MAX_BYTES);
    } finally {
      await client.close();
      fake.stop();
    }
  }, 30_000);

  test("보낸 뒤 답을 확인하지 못하면 모른다고 답하고 다시 보내지 않는다", async () => {
    const { fake, server } = setup();
    fake.on("POST", SEND, { error: {} }, 503);
    try {
      await withMcp(server, (client) =>
        expectFailure(client, "GMAIL_SEND_UNKNOWN", "send_file_to_self", input),
      );
      expect(fake.seen("POST", SEND)).toHaveLength(1);
    } finally {
      fake.stop();
    }
  });

  test("선언은 비서에게 보이지 않는 도구를 가리키고 상한이 코드와 같다", () => {
    expect(manifest.file_send.tool).toBe("send_file_to_self");
    expect(manifest.tools.send_file_to_self.control_plane_only).toBe(true);
    expect(manifest.file_send.max_bytes).toBe(FILE_SEND_MAX_BYTES);
    // 인코딩한 메일 전체가 Gmail 상한 25MB 안에 든다
    expect(((FILE_SEND_MAX_BYTES * 4) / 3) * (78 / 76) + 4096).toBeLessThan(
      25_000_000,
    );
  });
});
