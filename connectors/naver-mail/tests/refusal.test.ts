import { expect, spyOn, test } from "bun:test";
import { ImapSession } from "../src/imap-session.ts";
import { fakeImap, PASSWORD, USERNAME, withNaverMail } from "./fake-imap.ts";

const SERVER_TEXT = "secret upstream words";

test("연결 칸이 비었으면 접속하지 않고 연결 카드로 넘긴다", async () => {
  await withNaverMail({ env: {} }, async ({ call, fake }) => {
    const { value, isError } = await call("search_naver_mail");
    expect(isError).toBe(false);
    expect(value).toMatchObject({
      status: "HUMAN_ACTION_REQUIRED",
      handoff: { code: "NAVER_MAIL_UNAUTHORIZED", need: "connection" },
    });
    expect(fake.connections).toBe(0);
  });
});

test("네이버가 로그인을 거절하면 다시 접속하지 않고, 10분 뒤에만 다시 접속한다", async () => {
  let now = 0;
  await withNaverMail(
    {
      now: () => now,
      replies: {
        LOGIN: `TAG NO [AUTHENTICATIONFAILED] ${SERVER_TEXT}\r\n`,
      },
    },
    async ({ call, fake }) => {
      // 나란히 불러도 로그인은 한 번만 한다.
      const results = await Promise.all([
        call("list_naver_mail_folders"),
        call("list_naver_mail_folders"),
        call("search_naver_mail"),
      ]);
      expect(JSON.parse(results[0]!.text)).toEqual({
        error: { code: "NAVER_MAIL_UNAUTHORIZED" },
      });
      // 멈춘 동안에는 거절됐다는 말과 연결 카드를 되풀이하지 않고, 접속하지 않은 까닭과 남은 시간을 준다.
      expect(JSON.parse(results[2]!.text)).toEqual({
        error: {
          code: "NAVER_MAIL_PAUSED",
          reason: "login_refused",
          retry_after_seconds: 600,
        },
      });
      expect(fake.connections).toBe(1);
      for (const { text } of results)
        for (const secret of [SERVER_TEXT, PASSWORD, USERNAME])
          expect(text).not.toContain(secret);
      now = 10 * 60_000;
      await call("list_naver_mail_folders");
      expect(fake.connections).toBe(2);
    },
  );
});

for (const [title, options, reason] of [
  [
    "로그인 때 경고(ALERT)",
    { replies: { LOGIN: `TAG NO [ALERT] ${SERVER_TEXT}\r\n` } },
    "server_alert",
  ],
  [
    "로그인 뒤 경고(ALERT)",
    { replies: { EXAMINE: `* OK [ALERT] ${SERVER_TEXT}\r\nTAG OK done\r\n` } },
    "server_alert",
  ],
  [
    "관리자에게 문의하라는 거절",
    { replies: { LOGIN: `TAG NO [CONTACTADMIN] ${SERVER_TEXT}\r\n` } },
    "server_refused",
  ],
  [
    "메일함을 열 때의 거절",
    { replies: { EXAMINE: `TAG NO [CONTACTADMIN] ${SERVER_TEXT}\r\n` } },
    "server_refused",
  ],
  [
    "찾을 때의 횟수 제한",
    { replies: { SEARCH: `TAG NO [LIMIT] ${SERVER_TEXT}\r\n` } },
    "server_refused",
  ],
  [
    "첫 인사에서 끊음",
    { greeting: `* BYE ${SERVER_TEXT}\r\n` },
    "server_closed",
  ],
  [
    "찾는 도중 끊음",
    { replies: { SEARCH: `* BYE ${SERVER_TEXT}\r\n` } },
    "server_closed",
  ],
] as const)
  test(`네이버가 막으면 멈추고 다시 접속하지 않는다: ${title}`, async () => {
    await withNaverMail(options, async ({ call, fake }) => {
      const input = { subject: "예약" };
      const first = await call("search_naver_mail", input);
      expect(JSON.parse(first.text)).toEqual({
        error: { code: "NAVER_MAIL_BLOCKED", reason },
      });
      const second = await call("search_naver_mail", input);
      expect(second.value.error).toMatchObject({
        code: "NAVER_MAIL_PAUSED",
        reason,
      });
      for (const { text } of [first, second])
        expect(text).not.toContain(SERVER_TEXT);
      expect(fake.connections).toBe(1);
    });
  });

test("잠시 답하지 못하는 서버는 막힌 것으로 보지 않고, 스스로 다시 접속하지도 않는다", async () => {
  await withNaverMail(
    { replies: { LOGIN: "TAG NO [UNAVAILABLE] later\r\n" } },
    async ({ call, fake }) => {
      const { value } = await call("list_naver_mail_folders");
      expect(value.error.code).toBe("NAVER_MAIL_UNAVAILABLE");
      expect(fake.connections).toBe(1);
    },
  );
});

test("메일함을 열 때 잠시 답하지 못하면 없는 메일함으로 답하지 않는다", async () => {
  await withNaverMail(
    { replies: { EXAMINE: "TAG NO [UNAVAILABLE] later\r\n" } },
    async ({ call }) => {
      const { value } = await call("search_naver_mail");
      expect(value.error.code).toBe("NAVER_MAIL_UNAVAILABLE");
    },
  );
});

test("10분에 30번까지만 접속하고 언제 다시 되는지 알린다", async () => {
  let now = 0;
  await withNaverMail({ now: () => now }, async ({ call, fake }) => {
    for (let count = 0; count < 30; count += 1)
      expect((await call("list_naver_mail_folders")).isError).toBe(false);
    now = 60_000;
    const { value } = await call("list_naver_mail_folders");
    expect(value.error).toEqual({
      code: "NAVER_MAIL_RATE_LIMITED",
      retry_after_seconds: 540,
    });
    expect(fake.connections).toBe(30);
    now = 10 * 60_000;
    expect((await call("list_naver_mail_folders")).isError).toBe(false);
  });
});

test("답하지 않는 서버는 시간이 되면 끊고 실패로 끝낸다", async () => {
  const fake = await fakeImap({ replies: { LOGIN: null } });
  try {
    const session = new ImapSession(fake.connect());
    setTimeout(() => session.expire(), 50);
    await expect(session.login(USERNAME, PASSWORD)).rejects.toMatchObject({
      code: "NAVER_MAIL_UNAVAILABLE",
      diagnostic: { stage: "login", reason: "deadline" },
    });
  } finally {
    fake.stop();
  }
});

for (const [title, reply] of [
  ["괄호가 맞지 않는 응답", '* LIST (( "/" "INBOX"\r\nTAG OK done\r\n'],
  [
    "끝없이 겹친 응답",
    `* LIST ${"(".repeat(5_000)}${")".repeat(5_000)}\r\nTAG OK done\r\n`,
  ],
  ["상한을 넘는 크기를 적은 응답", "* LIST () {999999999}\r\n"],
] as const)
  test(`깨진 응답은 정해 둔 오류로 끝낸다: ${title}`, async () => {
    await withNaverMail({ replies: { LIST: reply } }, async ({ call }) => {
      const { text } = await call("list_naver_mail_folders");
      expect(JSON.parse(text)).toEqual({
        error: { code: "NAVER_MAIL_UNAVAILABLE" },
      });
    });
  });

test("진단 줄에 아이디, 비밀번호, 네이버가 준 글을 남기지 않는다", async () => {
  const written: string[] = [];
  const stderr = spyOn(process.stderr, "write").mockImplementation(
    (chunk: string | Uint8Array) => {
      written.push(String(chunk));
      return true;
    },
  );
  try {
    await withNaverMail(
      { replies: { LOGIN: `TAG NO ${SERVER_TEXT}\r\n` } },
      async ({ call }) => {
        await call("list_naver_mail_folders");
      },
    );
  } finally {
    stderr.mockRestore();
  }
  const log = written.join("");
  expect(log).toContain('"stage":"login"');
  for (const secret of [SERVER_TEXT, PASSWORD, USERNAME])
    expect(log).not.toContain(secret);
});
