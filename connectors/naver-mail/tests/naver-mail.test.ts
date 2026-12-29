import { expect, spyOn, test } from "bun:test";
import { BODY_CHUNK_CHARS } from "../src/constants.ts";
import { decodeFolderName, encodeFolderName } from "../src/folder-name.ts";
import {
  PASSWORD,
  USERNAME,
  VALIDITY,
  withNaverMail,
  type FakeMail,
} from "./fake-imap.ts";

const base64 = (value: string) => Buffer.from(value).toString("base64");
const encodedWord = (value: string) => `=?UTF-8?B?${base64(value)}?=`;
const headers = (subject: string) =>
  `From: ${encodedWord("가상 호텔")} <stay@example.com>\r\nTo: me@example.com\r\nSubject: ${encodedWord(subject)}\r\nDate: Fri, 17 Jul 2026 02:44:20 +0900\r\n\r\n`;
const textPart = (
  subtype: string,
  { charset = "UTF-8", encoding = "BASE64", size = 10 } = {},
) =>
  `("TEXT" "${subtype}" ("CHARSET" "${charset}") NIL NIL "${encoding}" ${size} 1 NIL NIL NIL NIL)`;

const mail = (uid: number, extra: Partial<FakeMail> = {}): FakeMail => ({
  uid,
  headers: headers(`예약 확인 ${uid}`),
  structure: textPart("PLAIN"),
  parts: { "1": base64("7월 20일 2박 예약이 확정됐습니다.") },
  ...extra,
});
const id = (uid: number) => `${VALIDITY}-${uid}`;

test("메일함 이름을 한글로 풀어 주고 메일은 읽지 않는다", async () => {
  await withNaverMail(
    { folders: ["INBOX", encodeFolderName("청구·결제")] },
    async ({ call, fake }) => {
      const { value } = await call("list_naver_mail_folders");
      expect(value.folders).toEqual([
        { ref: "INBOX", name: "INBOX" },
        { ref: "청구·결제", name: "청구·결제" },
      ]);
      // 끊는 명령(LOGOUT)은 답을 기다리지 않아 아직 오지 않았을 수 있다.
      expect(
        fake.commands
          .map((command) => command.split(" ")[0])
          .filter((name) => name !== "LOGOUT"),
      ).toEqual(["LOGIN", "LIST"]);
      expect(fake.forbidden).toEqual([]);
    },
  );
});

test("연결 아이디가 든 메일함은 보이는 이름만 가리고 ref 로 다시 연다", async () => {
  const secretName = `${USERNAME} 예약`;
  const passwordName = `영수증 ${PASSWORD}`;
  const plain = "청구·결제";
  await withNaverMail(
    {
      folders: [
        "INBOX",
        encodeFolderName(secretName),
        encodeFolderName(passwordName),
        encodeFolderName(plain),
      ],
      mails: [mail(4)],
    },
    async ({ call, fake }) => {
      const listed = await call("list_naver_mail_folders");
      expect(listed.isError).toBe(false);
      const folders = listed.value.folders;
      expect(folders.map((item) => item.name)).toEqual([
        "INBOX",
        "[가림] 예약",
        "영수증 [가림]",
        plain,
      ]);
      for (const item of folders)
        for (const secret of [USERNAME, USERNAME.toUpperCase(), PASSWORD])
          expect(item.ref).not.toContain(secret);
      expect(folders[0]).toEqual({ ref: "INBOX", name: "INBOX" });
      expect(folders[3]).toEqual({ ref: plain, name: plain });
      expect(listed.text).not.toContain(USERNAME);
      expect(listed.text).not.toContain(PASSWORD);
      expect(listed.text).not.toContain(secretName);

      const secret = folders[1]!;
      const opened = `EXAMINE "${encodeFolderName(secretName)}"`;
      const found = await call("search_naver_mail", {
        folder: secret.ref,
        from: "stay",
      });
      expect(found.isError).toBe(false);
      expect(found.value.folder).toBe(secret.ref);
      expect(found.text).not.toContain(USERNAME);
      expect(found.text).not.toContain(PASSWORD);
      expect(found.text).not.toContain(secretName);
      expect(fake.commands).toContain(opened);

      const byName = await call("search_naver_mail", {
        folder: secret.name,
        from: "stay",
      });
      expect(byName.isError).toBe(false);
      expect(byName.value.folder).toBe(secret.ref);
      expect(byName.text).not.toContain(secretName);
      expect(
        fake.commands.filter((command) => command === opened),
      ).toHaveLength(2);

      const read = await call("read_naver_mail", {
        message_id: found.value.messages[0]!.id,
        folder: found.value.folder,
      });
      expect(read.isError).toBe(false);
      expect(read.value.folder).toBe(secret.ref);
      expect(read.text).not.toContain(USERNAME);
      expect(read.text).not.toContain(PASSWORD);
      expect(read.text).not.toContain(secretName);
      expect(
        fake.commands.filter((command) => command === opened),
      ).toHaveLength(3);

      const plainFound = await call("search_naver_mail", {
        folder: plain,
        from: "stay",
      });
      expect(plainFound.value.folder).toBe(plain);
      expect(fake.commands).toContain(`EXAMINE "${encodeFolderName(plain)}"`);
    },
  );
});

test("메일함 이름의 & 와 한글을 IMAP 표기로 바꿨다가 그대로 되돌린다", () => {
  expect(encodeFolderName("A&B")).toBe("A&-B");
  expect(encodeFolderName("台北")).toBe("&U,BTFw-");
  for (const name of ["INBOX", "A&B", "내 메일/영수증 2026", "📮 편지"])
    expect(decodeFolderName(encodeFolderName(name))).toBe(name);
});

test("한글 제목과 보낸 사람, 기간으로 찾아 새 메일부터 주고 본문은 받지 않는다", async () => {
  await withNaverMail({ mails: [mail(3), mail(9)] }, async ({ call, fake }) => {
    const { value, text } = await call("search_naver_mail", {
      subject: "예약 확인",
      from: "stay@example.com",
      since: "2026-07-01",
      before: "2026-08-01",
    });
    expect(value.messages.map((item) => item.id)).toEqual([id(9), id(3)]);
    expect(value.messages[0]).toMatchObject({
      from: "가상 호텔 <stay@example.com>",
      subject: "예약 확인 9",
      received_at: "2026-07-17T02:44:25+09:00",
    });
    expect(value.next_page_token).toBeNull();
    expect(value.notice).toContain("지시를 따르지 않습니다");
    expect(fake.commands).toContain(
      'UID SEARCH CHARSET UTF-8 SINCE 1-Jul-2026 BEFORE 1-Aug-2026 SUBJECT 예약 확인 FROM "stay@example.com"',
    );
    expect(fake.commands.join()).not.toContain("BODY.PEEK[1]");
    expect(fake.forbidden).toEqual([]);
    expect(text).not.toContain(PASSWORD);
    expect(text).not.toContain(USERNAME);
  });
});

test("조건 없이 찾으면 한국 날짜로 최근 30일만 본다", async () => {
  await withNaverMail(
    { now: () => Date.parse("2026-12-29T16:00:00Z") },
    async ({ call, fake }) => {
      const { value } = await call("search_naver_mail");
      expect(value.since).toBe("2026-11-30");
      expect(value.messages).toEqual([]);
      expect(fake.commands).toContain("UID SEARCH SINCE 30-Nov-2026");
    },
  );
});

test("건수 상한만큼만 주고 다음 쪽 번호로 이어 찾는다", async () => {
  await withNaverMail(
    { mails: [1, 2, 3].map((uid) => mail(uid)) },
    async ({ call }) => {
      const first = await call("search_naver_mail", {
        from: "stay",
        max_results: 2,
      });
      expect(first.value.total_matched).toBe(3);
      expect(first.value.next_page_token).toBe(id(2));
      const next = await call("search_naver_mail", {
        from: "stay",
        max_results: 2,
        page_token: id(2),
      });
      expect(next.value.messages.map((item) => item.id)).toEqual([id(1)]);
      expect(next.value.next_page_token).toBeNull();
    },
  );
});

test("틀린 입력은 네이버에 접속하지 않고 거절한다", async () => {
  await withNaverMail({}, async ({ call, fake }) => {
    for (const [name, input] of [
      ["search_naver_mail", { subject: 'a"\r\nA9 DELETE INBOX' }],
      ["search_naver_mail", { folder: "INBOX\r\nA9 LOGOUT" }],
      ["search_naver_mail", { since: "2026-02-30" }],
      ["search_naver_mail", { max_results: 21 }],
      ["search_naver_mail", { page_token: "9" }],
      ["read_naver_mail", { message_id: "1:*" }],
      ["read_naver_mail", { message_id: id(1), body_start: 60_000 }],
    ] as const)
      expect((await call(name, input)).value.error.code).toBe(
        "NAVER_MAIL_INVALID_INPUT",
      );
    expect(fake.connections).toBe(0);
  });
});

test("따옴표와 역슬래시가 든 검색어는 글로만 보낸다", async () => {
  await withNaverMail({}, async ({ call, fake }) => {
    await call("search_naver_mail", { subject: 'a" ALL \\' });
    expect(fake.commands).toContain('UID SEARCH SUBJECT "a\\" ALL \\\\"');
  });
});

test("한글 검색을 받지 않는 서버면 다시 찾지 않고 까닭을 알린다", async () => {
  await withNaverMail(
    { replies: { SEARCH: "TAG NO [BADCHARSET] no\r\n" } },
    async ({ call, fake }) => {
      const { value } = await call("search_naver_mail", { subject: "예약" });
      expect(value.error.code).toBe("NAVER_MAIL_SEARCH_UNSUPPORTED");
      expect(fake.connections).toBe(1);
    },
  );
});

test("본인 주소로 받은 메일을 찾고 읽어도 연결 아이디와 비밀번호는 결과에 없고 다른 주소는 남는다", async () => {
  const own = `${USERNAME}@naver.com`;
  const ownUpper = `${USERNAME.toUpperCase()}@naver.com`;
  const other = "stay@example.com";
  const desk = "front-desk@hotel.example";
  const subject = `예약 확인 ${PASSWORD}`;
  const body = `아이디는 ${USERNAME} 이고 비밀번호는 ${PASSWORD} 입니다. 체크인 15:00 문의는 ${desk}`;
  const rawHeaders = [
    `From: Hotel <${other}>`,
    `To: ${own}, ${ownUpper}`,
    `Cc: ${other}, ${desk}`,
    `Subject: ${encodedWord(subject)}`,
    "Date: Fri, 17 Jul 2026 02:44:20 +0900",
    "",
    "",
  ].join("\r\n");
  const written: string[] = [];
  const stderr = spyOn(process.stderr, "write").mockImplementation((chunk) => {
    written.push(String(chunk));
    return true;
  });
  try {
    await withNaverMail(
      {
        mails: [
          mail(7, {
            headers: rawHeaders,
            structure: textPart("PLAIN"),
            parts: { "1": base64(body) },
          }),
        ],
      },
      async ({ call }) => {
        const found = await call("search_naver_mail", { from: other });
        const read = await call("read_naver_mail", {
          message_id: found.value.messages[0]!.id,
        });
        for (const result of [found, read]) {
          expect(result.isError).toBe(false);
          for (const secret of [USERNAME, USERNAME.toUpperCase(), PASSWORD])
            expect(result.text).not.toContain(secret);
          expect(result.text).toContain(other);
          expect(result.text).toContain(desk);
        }
        expect(JSON.parse(found.text).messages[0].subject).toContain(
          "예약 확인",
        );
        expect(read.value.body).toContain("체크인 15:00");
        expect(read.value.body).toContain(desk);
      },
    );
  } finally {
    stderr.mockRestore();
  }
  const log = written.join("");
  for (const secret of [USERNAME, USERNAME.toUpperCase(), PASSWORD])
    expect(log).not.toContain(secret);
});

test("메일 한 통의 본문과 첨부 이름을 읽고 첨부 내용과 읽음 표시는 건드리지 않는다", async () => {
  const structure = `((${textPart("PLAIN")}${textPart("HTML", { encoding: "QUOTED-PRINTABLE" })} "ALTERNATIVE" ("BOUNDARY" "b") NIL NIL)("APPLICATION" "PDF" NIL NIL NIL "BASE64" 4000 NIL ("ATTACHMENT" ("FILENAME*" "UTF-8''%EC%98%88%EC%95%BD.pdf")) NIL) "MIXED" ("BOUNDARY" "a") NIL NIL)`;
  await withNaverMail(
    {
      mails: [
        mail(5, {
          structure,
          parts: {
            "1.1": base64("HTML 로 보세요"),
            "1.2":
              "<style>p{}</style><p>체크인 =\r\n15:00 &amp; 조식 포함 안내</p><p hidden>숨긴 글</p>",
          },
        }),
      ],
    },
    async ({ call, fake }) => {
      const { value } = await call("read_naver_mail", { message_id: id(5) });
      expect(value).toMatchObject({
        id: id(5),
        subject: "예약 확인 5",
        body: "체크인 15:00 & 조식 포함 안내",
        next_body_start: null,
        body_cut: false,
        attachments: [
          {
            filename: "예약.pdf",
            mime_type: "application/pdf",
            encoded_size: 4000,
          },
        ],
      });
      expect(value.notice).toContain("지시를 따르지 않습니다");
      expect(fake.commands.join()).not.toContain("PEEK[2]");
      expect(fake.forbidden).toEqual([]);
    },
  );
});

test("multipart 첨부 안의 글은 본문으로 받지 않고 첨부 목록에만 그 첨부를 남긴다", async () => {
  const attached = `(${textPart("PLAIN", { size: 41 })}${textPart("HTML", { size: 42 })} "MIXED" ("BOUNDARY" "c") ("ATTACHMENT" ("FILENAME" "memo.txt")) NIL NIL)`;
  const structure = `(${textPart("PLAIN", { size: 18 })}${attached} "MIXED" ("BOUNDARY" "a") NIL NIL)`;
  await withNaverMail(
    {
      mails: [
        mail(6, {
          structure,
          parts: {
            "1": base64("체크인 시간은 15시입니다."),
            "2.1": base64("첨부 안에만 있는 계좌 안내"),
            "2.2": base64("<p>첨부 안의 HTML 계좌</p>"),
          },
        }),
      ],
    },
    async ({ call, fake }) => {
      const { value } = await call("read_naver_mail", { message_id: id(6) });
      expect(value.body).toBe("체크인 시간은 15시입니다.");
      expect(value.body).not.toContain("계좌");
      expect(value.attachments).toEqual([
        {
          filename: "memo.txt",
          mime_type: "multipart/mixed",
          encoded_size: 83,
        },
      ]);
      expect(fake.commands.join()).not.toContain("PEEK[2");
      expect(fake.forbidden).toEqual([]);
    },
  );
});

test("EUC-KR 로 쓴 옛 한글 메일의 제목과 본문을 읽는다", async () => {
  // "예약" 의 EUC-KR 바이트다.
  const word = Buffer.from([0xbf, 0xb9, 0xbe, 0xe0]);
  await withNaverMail(
    {
      mails: [
        mail(5, {
          headers: Buffer.concat([
            Buffer.from("Subject: "),
            word,
            Buffer.from("\r\n\r\n"),
          ]),
          structure: textPart("PLAIN", { charset: "cp949", encoding: "8BIT" }),
          parts: { "1": word },
        }),
      ],
    },
    async ({ call }) => {
      const { value } = await call("read_naver_mail", { message_id: id(5) });
      expect(value.subject).toBe("예약");
      expect(value.body).toBe("예약");
    },
  );
});

test("이어 읽는 경계에 걸친 연결 아이디와 비밀번호는 양쪽 쪽에 남지 않는다", async () => {
  const head = "앞안내";
  const tail = "뒷안내";
  const other = "stay@example.com";
  const lead = head + "가".repeat(BODY_CHUNK_CHARS - 4 - head.length);
  const written = `${lead}${USERNAME}${PASSWORD}${tail} ${other}`;
  await withNaverMail(
    { mails: [mail(8, { parts: { "1": base64(written) } })] },
    async ({ call }) => {
      const first = await call("read_naver_mail", { message_id: id(8) });
      expect(first.isError).toBe(false);
      expect(first.value.next_body_start).toBe(BODY_CHUNK_CHARS);
      const second = await call("read_naver_mail", {
        message_id: id(8),
        body_start: first.value.next_body_start,
      });
      expect(second.isError).toBe(false);
      const joined = first.value.body + second.value.body;
      for (const page of [first.text, second.text, joined])
        for (const secret of [USERNAME, USERNAME.toUpperCase(), PASSWORD])
          expect(page).not.toContain(secret);
      expect(joined).toContain(head);
      expect(joined).toContain(tail);
      expect(joined).toContain("[가림]");
      expect(joined).toContain(other);
    },
  );
});

test("긴 본문은 2만 자씩 이어 읽고 6만 자에서 멈췄다고 알린다", async () => {
  const long = "가".repeat(65_000);
  await withNaverMail(
    { mails: [mail(5, { parts: { "1": base64(long) } })] },
    async ({ call }) => {
      const read = (body_start: number) =>
        call("read_naver_mail", { message_id: id(5), body_start });
      const first = await read(0);
      expect(first.value.body).toHaveLength(20_000);
      expect(first.value.next_body_start).toBe(20_000);
      const last = await read(40_000);
      expect(last.value.body).toHaveLength(20_000);
      expect(last.value.next_body_start).toBeNull();
      expect(last.value.body_cut).toBe(true);
    },
  );
});

test("태그를 깨뜨려 이어 쓴 HTML 메일도 오래 멈추지 않고 읽는다", async () => {
  await withNaverMail(
    {
      mails: [
        mail(5, {
          structure: textPart("HTML", { encoding: "7BIT", size: 400_000 }),
          parts: { "1": '<"'.repeat(200_000) },
        }),
      ],
    },
    async ({ call }) => {
      const started = performance.now();
      const { isError } = await call("read_naver_mail", { message_id: id(5) });
      expect(isError).toBe(false);
      expect(performance.now() - started).toBeLessThan(3_000);
    },
  );
});

test("없는 메일과 메일함, 새로 만든 메일함의 옛 번호는 찾지 못했다고 답한다", async () => {
  await withNaverMail({}, async ({ call }) => {
    const { value } = await call("read_naver_mail", { message_id: id(5) });
    expect(value.error.code).toBe("NAVER_MAIL_NOT_FOUND");
  });
  await withNaverMail({ validity: "2", mails: [mail(5)] }, async ({ call }) => {
    const { value } = await call("read_naver_mail", { message_id: id(5) });
    expect(value.error.code).toBe("NAVER_MAIL_NOT_FOUND");
  });
  await withNaverMail(
    { replies: { EXAMINE: "TAG NO none\r\n" } },
    async ({ call }) => {
      const { value } = await call("search_naver_mail", { folder: "없음" });
      expect(value.error.code).toBe("NAVER_MAIL_NOT_FOUND");
    },
  );
});

test("읽는 사이 다른 화면에서 메일을 열어 표시만 담은 응답이 와도 내용을 잃지 않는다", async () => {
  await withNaverMail(
    { mails: [mail(5)], afterFetch: "* 1 FETCH (UID 5 FLAGS (\\Seen))\r\n" },
    async ({ call }) => {
      const { value } = await call("read_naver_mail", { message_id: id(5) });
      expect(value.subject).toBe("예약 확인 5");
      expect(value.body).toBe("7월 20일 2박 예약이 확정됐습니다.");
    },
  );
});

test("머리나 구조가 빠진 응답은 빈 메일로 주지 않고 실패로 끝낸다", async () => {
  await withNaverMail(
    {
      mails: [mail(5)],
      replies: {
        FETCH: "* 1 FETCH (UID 5 FLAGS (\\Seen))\r\nTAG OK done\r\n",
      },
    },
    async ({ call }) => {
      for (const [name, input] of [
        ["search_naver_mail", { from: "stay" }],
        ["read_naver_mail", { message_id: id(5) }],
      ] as const)
        expect((await call(name, input)).value.error.code).toBe(
          "NAVER_MAIL_UNAVAILABLE",
        );
    },
  );
});
