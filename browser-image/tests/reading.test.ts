import assert from "node:assert/strict";
import test from "node:test";
import sites from "./fixtures/service/sites.json" with { type: "json" };
import { allowSite, siteHost } from "../service/sites.ts";
import { pageExpression } from "../service/page-read.ts";
import { limits } from "../service/read-values.ts";
import type { Command } from "../service/stream-cdp.ts";
import { TabInputs } from "../service/stream-input.ts";

test("플러그인이 맡는 사이트는 첫 일치 항목으로 거절하고, 앞 Control Plane 이 보낸 그룹 차단 목록은 읽지 않는다", () => {
  const url = "https://x.example.org/home?q=hidden";
  const ownedSites = [
    { host: "example.org", connectorId: "first" },
    { host: "x.example.org", connectorId: "second" },
  ];
  assert.throws(() => allowSite(url, { ownedSites }), {
    code: "owned_site",
    detail: { connectorId: "first" },
  });
  assert.equal(
    allowSite(url, { blockedSites: ["example.org"], ownedSites: [] } as never),
    "x.example.org",
  );
  assert.equal(
    siteHost("https://user@Example.org.:443/search?q=a|b"),
    "example.org",
  );
});

test("도구와 공유하는 견본에서 사이트 이름과 내부 주소 거절, 소유 판정이 같다", () => {
  for (const entry of sites) {
    assert.equal(siteHost(entry.url), entry.host);
    if (!entry.error) assert.equal(allowSite(entry.url, entry), entry.host);
    else
      assert.throws(() => allowSite(entry.url, entry), {
        code: entry.error,
        detail: entry.connectorId ? { connectorId: entry.connectorId } : {},
      });
  }
});

test(
  "격리 Chromium에서 글 칸의 현재 값과 잘림을 읽고 민감한 입력 신호를 확인한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      const page = await context.newPage();
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: route.request().url().endsWith("/lock")
            ? `<label>인증번호<input oninput="this.readOnly = true"></label>`
            : route.request().url().startsWith("https://sub.")
              ? `<label>인증번호<input maxlength=1 oninput="next.focus()"></label><input id=next>`
              : "<title>편집</title>",
        }),
      );
      await page.goto("https://example.org/form");
      const session = await context.newCDPSession(page);
      const { frameTree } = await session.send("Page.getFrameTree");
      const { executionContextId } = await session.send(
        "Page.createIsolatedWorld",
        { frameId: frameTree.frame.id },
      );
      const read = async (purchaseAssigned = false) => {
        const { result, exceptionDetails } = await session.send(
          "Runtime.evaluate",
          {
            contextId: executionContextId,
            expression: pageExpression({
              op: "read",
              fieldValues: true,
              purchaseAssigned,
            }),
            returnByValue: true,
          },
        );
        assert.equal(exceptionDetails, undefined);
        return result.value;
      };
      await page.setContent(`
        <label>제목<input value="옛 제목"></label>
        <label>소개<textarea>옛 소개</textarea></label>
        <label>경력<textarea>${"경".repeat(limits.MAX_FIELD_VALUE + 1)}</textarea></label>
        <label>프로젝트<textarea>${"일".repeat(limits.MAX_FIELD_VALUE)}</textarea></label>
      `);
      await page.getByLabel("제목").fill("새 제목");
      await page.getByLabel("소개").fill("첫 줄\n둘째 줄");
      const plain = await read();
      assert.equal(plain.elements[0].value, "새 제목");
      assert.equal(plain.elements[1].value, "첫 줄\n둘째 줄");
      assert.ok(!JSON.stringify(plain.login_context).includes("새 제목"));
      assert.ok(!JSON.stringify(plain.login_context).includes("둘째 줄"));
      assert.equal(plain.login_context.timeOrigin, Number(plain.document));
      assert.equal(plain.elements[2].value.length, limits.MAX_FIELD_VALUE);
      assert.equal(plain.elements[2].value_truncated, true);
      assert.equal(plain.elements[3].value_truncated, true);
      assert.equal(
        plain.elements.reduce((length, item) => length + item.value.length, 0),
        limits.MAX_FIELD_VALUES,
      );

      // 이력서의 기간과 바코드는 번호와 닮아도 그대로 읽어, 읽은 글을 고쳐 다시 넣어도 원문을 덮지 않는다
      const periods =
        "2019-2020 2021-2022 근무\n2019 2020 2021 2022 성과\n2017 2018 2019 2020 수상\n8801234567893 8801062267897 상품";
      await page.setContent("<label>경력<textarea></textarea></label>");
      await page.getByLabel("경력").fill(periods);
      const [career] = (await read()).elements;
      assert.equal(career.value, periods);
      assert.equal(career.value_redacted, undefined);
      await page.getByLabel("경력").fill(career.value + "\n추가한 줄");
      assert.equal(
        await page.getByLabel("경력").inputValue(),
        periods + "\n추가한 줄",
      );
      // 카드번호와 주민등록번호는 연도 뒤에 붙어 있어도 가린다. 2020년 10월부터 받은 주민등록번호는 검증 숫자가 맞지 않아도 가린다
      for (const [text, shown] of [
        ["2019 4111 1111 1111 1111 뒤", "2019 [가림] 뒤"],
        ["카드 5555555555554444 뒤", "카드 [가림] 뒤"],
        ["3782-822463-10005", "[가림]"],
        ["9001011234568 뒤", "[가림] 뒤"],
        ["2103043123457 뒤", "[가림] 뒤"],
        ["2021 9203042123459 뒤", "2021 [가림] 뒤"],
        ["9502145123457 뒤", "[가림] 뒤"],
        // 바코드의 검증 숫자가 맞아도 880 으로 시작하지 않거나, 주민등록번호의 검증 숫자까지 맞으면 가린다
        ["2103044123457 뒤", "[가림] 뒤"],
        ["8801234567890 뒤", "[가림] 뒤"],
        ["8801234567891 뒤", "[가림] 뒤"],
        ["900101-1234567 뒤", "[가림] 뒤"],
      ]) {
        await page.getByLabel("경력").fill(text!);
        assert.equal((await read()).elements[0].value, shown);
      }

      // 연도 넷을 카드 번호로 보지 않는 것은 글 안에서만이다. 카드번호 칸이나 결제 화면이면 같은 값도 주지 않는다
      for (const [html, purchase] of [
        ['<label>번호<input autocomplete="cc-number"></label>', false],
        ["<label>카드번호<input></label>", false],
        [
          "<h1>주문서</h1><label>메모<input></label><button>결제하기</button>",
          true,
        ],
      ] as const) {
        await page.setContent(html);
        await page.locator("input").fill("2017 2018 2019 2020");
        const card = await read(purchase);
        assert.ok(!JSON.stringify(card).includes("2017"), html);
        assert.equal(card.elements[0].value_withheld, true, html);
      }

      // 주소의 퍼센트 글자를 풀 수 없는 그림이 있어도 화면을 읽는다
      for (const src of ["/%C0%CC.jpg", "/sale-50%.png"]) {
        await page.setContent(
          `<p>본문</p><label>검색<input value="검색어"></label><a href="/x"><img src="${src}" style="display:block;width:80px;height:40px"></a>`,
        );
        const pictured = await read();
        assert.ok(pictured.text.includes("본문"));
        assert.equal(pictured.elements[0].value, "검색어");
        assert.equal(pictured.login_context.fields.length, 1);
      }

      // 행 제목과 열 제목이 함께 있는 표에서는 둘 다 판단에 넣는다. 합친 칸이 있어도 열이 밀리지 않는다
      await page.setContent(`
        <table><thead><tr><th>구분</th><th>이름</th><th>주민번호 앞자리</th></tr></thead><tbody>
          <tr><th>1</th><td><input name=name1 value=이름값></td><td><input name=front1 value=900101></td></tr>
          <tr><th>2</th><td><input name=name2 value=이름값></td><td><input name=front2 value=910202></td></tr></tbody></table>
        <table><tr><th></th><th>관계</th><th>주민번호 앞자리</th></tr>
          <tr><th rowspan=2>가족</th><td><input name=rel1 value=부></td><td><input name=front3 value=600101></td></tr>
          <tr><td><input name=rel2 value=모></td><td><input name=front4 value=610202></td></tr></table>
        <table><thead><tr><th rowspan=2>이름</th><th colspan=2>주민등록번호</th></tr><tr><th>앞</th><th>뒤</th></tr></thead>
          <tr><td><input name=name5 value=이름값></td><td><input name=front5 value=620303></td><td><input name=back5 value=1234567></td></tr></table>
      `);
      const family = await read();
      const contexts = Object.fromEntries(
        family.login_context.fields.map((field) => [field.name, field.context]),
      );
      assert.deepEqual(contexts, {
        name1: ["1", "이름"],
        front1: ["1", "주민번호 앞자리"],
        name2: ["2", "이름"],
        front2: ["2", "주민번호 앞자리"],
        rel1: ["가족", "관계"],
        front3: ["가족", "주민번호 앞자리"],
        rel2: ["가족", "관계"],
        front4: ["가족", "주민번호 앞자리"],
        name5: ["이름"],
        front5: ["주민등록번호", "앞"],
        back5: ["주민등록번호", "뒤"],
      });

      // 칸의 상한과 화면 합계의 상한에 걸친 연락처는 앞부분도 남기지 않는다
      const contacts = [
        ["010-6182-9374", "010-6182-9"],
        ["probe.user@example.invalid", "probe.user@"],
      ];
      for (const [contact, front] of contacts) {
        const lead = "가".repeat(limits.MAX_FIELD_VALUE - front.length - 1);
        const total = limits.MAX_FIELD_VALUES - limits.MAX_FIELD_VALUE;
        await page.setContent(`
          <label>경력<textarea>${lead} ${contact} 뒤</textarea></label>
          <label>소개<textarea>${"나".repeat(total - 100)}</textarea></label>
          <label>메모<textarea>${"다".repeat(99 - front.length)} ${contact} 뒤</textarea></label>
        `);
        const [field, , last] = (await read()).elements;
        assert.equal(field.value, `${lead} [가림] 뒤`);
        assert.equal(field.value_redacted, true);
        assert.ok(last.value.includes(" [가림]"));
        assert.equal(last.value_redacted, true);
        for (const row of [field, last]) {
          assert.ok(!row.value.includes(front));
          assert.ok(!/\d|@/.test(row.value));
        }
      }

      // 인증번호와 앱에 넣을 코드는 사용자에게 알려 줄 값이라 로그인 화면이어도 준다
      for (const [html, shown] of [
        [`<label>인증번호<input readonly value="787878"></label>`, "787878"],
        [`<label>인증번호<input disabled value="787878"></label>`, "787878"],
        [
          `<input autocomplete=one-time-code readonly value="787878">`,
          "787878",
        ],
        // 고칠 수 있는 칸의 값은 사용자가 넣은 것일 수 있다
        [`<label>인증번호<input value="787878"></label>`, undefined],
        [`<input autocomplete=one-time-code value="787878">`, undefined],
        // 서버가 카드로 받아 넣은 칸은 뒤에 읽기 전용으로 바뀌어도 주지 않는다
        [
          `<label>인증번호<input readonly data-fos-filled value="787878"></label>`,
          undefined,
        ],
        [
          `<h2>앱카드 로그인</h2><div><p>7자리 인증코드</p><input readonly value="1364319"></div><input type=password>`,
          "1364319",
        ],
        [
          `<div><button>인증번호 받기</button><input aria-label="휴대폰" value="01012345678"></div>`,
          undefined,
        ],
        [
          `<div><p>인증번호</p><input aria-label="생년월일" value="900101"></div>`,
          undefined,
        ],
        [`<label>비밀번호<input value="123456"></label>`, undefined],
        [`<label>카드 보안코드 인증번호<input value="123"></label>`, undefined],
        [
          `<ol><li>앱에서 PC결제 선택</li><li>7자리 인증코드 입력 또는 QR코드 촬영<div><p>남은 시간 4분 52초</p><div><span>7자리 인증코드</span><div><input type=tel readonly value="1364319"></div></div></div></li><li>결제비밀번호 6자리 입력</li></ol>`,
          "1364319",
        ],
        // 이름이 표나 묶음의 제목, 가까운 글에 있는 본인 정보와 비밀 값이다
        ...[
          "비밀번호",
          "주민등록번호 앞 6자리",
          "카드번호",
          "휴대폰",
          "생년월일",
          "아이디",
        ].flatMap((name) =>
          ["", "readonly"].flatMap((state) => [
            [
              `<table><tr><th>${name}</th><td><input ${state} value="900101"><button>인증번호 받기</button></td></tr></table>`,
              undefined,
            ] as const,
            [
              `<dl><dt>${name}</dt><dd><div><input ${state} value="900101"><span>인증번호</span></div></dd></dl>`,
              undefined,
            ] as const,
            [
              `<div><span>${name}</span><div><input ${state} value="900101"><a href="#">인증번호 재발송</a></div></div>`,
              undefined,
            ] as const,
          ]),
        ),
        ...[
          "회원번호",
          "고객번호",
          "ID",
          "PIN",
          "계좌번호",
          "핸드폰 번호",
          "본인확인",
        ].map(
          (name) =>
            [
              `<div><label>${name} <input value="20231234"></label><button>인증번호 받기</button></div>`,
              undefined,
            ] as const,
        ),
        ...[
          "인증번호 받을 핸드폰",
          "인증번호 받을 ID",
          "자동입력 방지 인증코드",
        ].map(
          (name) =>
            [
              `<label>${name} <input value="839201"></label>`,
              undefined,
            ] as const,
        ),
        [
          `<div><p>인증번호를 보냈습니다</p><input readonly value="12345678"></div>`,
          undefined,
        ],
      ] as const) {
        await page.setContent(html);
        const field = (await read()).elements.find(
          (row: { kind: string }) => row.kind === "input",
        );
        assert.equal(field.shown_code, shown, html);
      }

      // 끼워진 화면은 사용자가 넣은 값인지 다 알 수 없어 코드를 주지 않고 값이 있다고만 알린다
      await page.setContent(
        `<label>인증번호<input readonly value="787878"></label>`,
      );
      const framed = await page.evaluate(
        pageExpression({ op: "read", inner: true }),
      );
      assert.ok(!JSON.stringify(framed).includes("787878"));
      assert.equal(framed.elements[0].value_present, true);

      // 원격 화면에서 사용자가 직접 넣은 번호는 사이트가 칸을 잠가도 주지 않는다
      await page.setContent(`<label>인증번호<input></label>`);
      await read();
      await page.locator("input").focus();
      await page.keyboard.insertText("787878");
      await page.evaluate(() => {
        document.querySelector("input")!.readOnly = true;
      });
      const typed = await read();
      assert.ok(!JSON.stringify(typed).includes("787878"));

      // 비서가 한 번도 읽지 않은 화면에서 넣은 번호도 같다. 원격 화면은 글자를 보내기 전에 칸에 표시를 남긴다
      const screen = await page.context().newCDPSession(page);
      for (const html of [
        `<label>인증번호<input autofocus></label>`,
        `<div id=host></div><script>host.attachShadow({mode:"open"}).innerHTML="<label>인증번호<input></label>"</script>`,
      ]) {
        await page.setContent(html);
        await page.locator("input").focus();
        await new TabInputs(
          screen.send.bind(screen) as unknown as Command,
          {},
          async () => {},
          async () => true,
        ).run({ type: "text", text: "787878" });
        await page.locator("input").evaluate((el: HTMLInputElement) => {
          el.readOnly = true;
        });
        const first = await read();
        assert.ok(!JSON.stringify(first).includes("787878"), html);
      }
      // 붙여넣자마자 사이트가 잠그는 칸도 같다. 칸을 눌러 보기만 한 코드는 준다
      const lock = `oninput="this.readOnly = true"`;
      const quick = new TabInputs(
        screen.send.bind(screen) as unknown as Command,
        {},
        async () => {},
        async () => true,
      );
      for (let index = 0; index < 20; index++) {
        await page.setContent(`<label>인증번호<input ${lock}></label>`);
        await page.locator("input").focus();
        await quick.run({ type: "text", text: "787878" });
        assert.equal(await page.locator("input").inputValue(), "787878");
        assert.ok(!JSON.stringify(await read()).includes("787878"));
      }
      await page.setContent(
        `<label>인증번호<input readonly value=123456></label>`,
      );
      await page.locator("input").focus();
      await quick.watch();
      assert.ok(JSON.stringify(await read()).includes("123456"));

      // 하위 도메인의 끼워진 화면에서 칸을 누르고 한 글자씩 넣어도 모든 칸에 표시가 남는다
      await page.setContent(
        `<iframe src="https://sub.example.org/code"></iframe>`,
      );
      const send = screen.send.bind(screen) as unknown as Command;
      const inner = page.frameLocator("iframe").locator("input");
      // 누르지 않고 초점만 있는 칸에 붙여넣자마자 잠겨도 표시가 남는다
      await page.setContent(
        `<iframe src="https://sub.example.org/lock"></iframe>`,
      );
      await inner.first().focus();
      const pasted = Promise.withResolvers<void>();
      let marked = 0;
      await new TabInputs(
        async (method, params) => {
          const reply = await send(method, params);
          if (params?.contextId && ++marked === 2) pasted.resolve();
          return reply;
        },
        {},
        async () => {},
        async () => true,
      ).run({ type: "text", text: "787878" });
      await pasted.promise;
      assert.deepEqual(
        await inner.first().evaluate((el) => {
          const input = el as HTMLInputElement;
          return [
            input.value,
            input.readOnly,
            input.hasAttribute("data-fos-filled"),
          ];
        }),
        ["787878", true, true],
      );
      await page.setContent(
        `<iframe src="https://sub.example.org/code"></iframe>`,
      );
      const box = (await inner.first().boundingBox())!;
      const watched = Promise.withResolvers<void>();
      let count = 0;
      const remote = new TabInputs(
        async (method, params) => {
          const reply = await send(method, params);
          // 최상위 문서 다음이 끼워진 화면이다
          if (params?.contextId && ++count === 2) watched.resolve();
          return reply;
        },
        {},
        async () => {},
        async () => true,
      );
      remote.viewport = { width: 1, height: 1 };
      const point = { x: box.x + 3, y: box.y + 3, type: "mouse" } as const;
      await remote.run({ ...point, action: "down" });
      await remote.run({ ...point, action: "up" });
      await watched.promise;
      for (const text of ["7", "8"]) await remote.run({ type: "text", text });
      assert.deepEqual(
        await inner.evaluateAll((all) =>
          all.map((el) => [
            (el as HTMLInputElement).value,
            el.hasAttribute("data-fos-filled"),
          ]),
        ),
        [
          ["7", true],
          ["8", true],
        ],
      );

      const secrets = [
        ["<input type=password>", "probe-password"],
        ["<input autocomplete=one-time-code>", "787878"],
        ["<input autocomplete=cc-number>", "4111-1111-1111-1111"],
        ["<input inputmode=tel>", "010-0000-1212"],
        ["<input type=email>", "probe@example.invalid"],
        ["<input autocomplete=username>", "probe-username"],
        ['<input style="-webkit-text-security:disc">', "probe-masked"],
      ];
      for (const [html, secret] of secrets) {
        await page.setContent(html);
        await page.locator("input,textarea").fill(secret);
        const result = await read();
        assert.ok(!JSON.stringify(result).includes(secret));
        assert.equal(result.elements[0].value_withheld, true);
        assert.equal(result.elements[0].value_present, true);
        assert.equal(result.elements[0].value_truncated, undefined);
      }

      await page.setContent(`
        <table><tr><th>휴대폰</th><td><input name=hp1 value=010><input name=hp2 value=6182><input name=hp3 value=9374></td></tr>
        <tr><th>주민등록번호</th><td><input name=jumin1 value=900101><input name=jumin2 value=1234567></td></tr>
        <tr><th>이메일</th><td><input name=mail_id value=probe-mail><input name=domain value=example.invalid></td></tr></table>
        <dl><dt>카드번호</dt><dd><input name=card1 value=4111><input name=card2 value=1111></dd></dl>
        <fieldset><legend>계정 정보</legend><label for=pin>PIN</label><input id=pin value=3874><input name=userPw value=probe-pw></fieldset>
        <label>기타<textarea readonly>경력 2019 2020 2021 900101-1234567 5555 5555 5555 4444</textarea></label>
        <label>빈 칸<input></label>
        <label>수량<input inputmode=numeric value=3></label>
      `);
      const grouped = await read();
      const fields = grouped.login_context.fields;
      assert.deepEqual(fields.find((field) => field.name === "hp1").context, [
        "휴대폰",
      ]);
      assert.deepEqual(
        fields.find((field) => field.name === "jumin2").context,
        ["주민등록번호"],
      );
      assert.deepEqual(
        fields.find((field) => field.name === "mail_id").context,
        ["이메일"],
      );
      assert.deepEqual(fields.find((field) => field.name === "card1").context, [
        "카드번호",
      ]);
      assert.ok(
        fields
          .find((field) => field.id === "pin")
          .context.includes("계정 정보"),
      );
      assert.ok(!JSON.stringify(grouped.login_context).includes("probe-pw"));
      assert.ok(!JSON.stringify(grouped.login_context).includes("6182"));
      assert.equal(
        grouped.elements.find((row) => row.label === "기타").value,
        "경력 2019 2020 2021 [가림] [가림]",
      );
      assert.equal(
        grouped.elements.find((row) => row.label === "기타").value_redacted,
        true,
      );
      assert.equal(
        grouped.elements.find((row) => row.label === "빈 칸").value_empty,
        true,
      );

      await page.setContent(`
        <table><tr><th>이름</th><td><input name=nameA value=이름값></td>
          <th>주민등록번호</th><td><input name=identityA value=900101></td></tr></table>
        <table><thead><tr><th>이름</th><th>주민등록번호</th></tr></thead>
          <tbody><tr><td><input name=nameB value=이름값></td>
          <td><input name=identityB value=1234567></td></tr></tbody></table>
        <label>전각 번호<textarea>내용 ９００１０１－１２３４５６７ 뒤</textarea></label>
        <label>전화 국가 번호<select autocomplete="tel-country-code"><option>+82</option><option>+1</option></select></label>
      `);
      const table = await read();
      for (const name of ["identityA", "identityB"]) {
        assert.deepEqual(
          table.login_context.fields.find((field) => field.name === name)
            .context,
          ["주민등록번호"],
        );
      }
      for (const name of ["nameA", "nameB"]) {
        assert.deepEqual(
          table.login_context.fields.find((field) => field.name === name)
            .context,
          ["이름"],
        );
      }
      assert.equal(
        table.elements.find((row) => row.label === "전각 번호").value,
        "내용 [가림] 뒤",
      );
      assert.deepEqual(
        table.elements.find((row) => row.kind === "select").options,
        ["+82", "+1"],
      );

      for (const html of [
        '<h1>얼마를 보낼까요?</h1><label>받는 분<input value="가상인물"></label><button>송금하기</button>',
        '<div>계좌이체</div><label>입금 계좌<input value="가상계좌"></label><button>다음</button>',
        '<h1>Send money</h1><label>Recipient<input value="Example Person"></label><button>Continue</button>',
        '<h1>Payment</h1><label>Name on card<input value="Example Person"></label><button>Pay $20.00</button>',
        '<h1>로그인</h1><label>아이디<input value="probe-account"></label><button>다음</button>',
      ]) {
        await page.setContent(html);
        const result = await read();
        assert.ok(
          result.login_context.elements.some((row) => row.tag === "button"),
        );
        assert.ok(
          !JSON.stringify(result.login_context).includes("probe-account"),
        );
        assert.ok(
          !JSON.stringify(result.login_context).includes("Example Person"),
        );
      }

      for (const [html, purchase] of [
        [
          "<h1>로그인</h1><input type=password><input value=must-not-read>",
          false,
        ],
        [
          "<h1>주문서</h1><input value=must-not-read><button>결제하기</button>",
          true,
        ],
        [
          "<h1>이체 확인</h1><input value=must-not-read><button>확인</button>",
          false,
        ],
      ] as const) {
        await page.setContent(html);
        const result = await read(purchase);
        assert.ok(!JSON.stringify(result).includes("must-not-read"));
        assert.ok(result.elements.every((row) => !("value" in row)));
      }
      await page.setContent(
        "<label>소개<input value=must-not-read></label><div id=host></div>",
      );
      await page.locator("#host").evaluate((host) => {
        host.attachShadow({ mode: "open" }).innerHTML =
          '<input type="password">';
      });
      assert.ok(!(await read()).elements.some((row) => "value" in row));

      await page.setContent(
        '<label>소개<input value=must-not-read></label><iframe srcdoc="<p>끼워진 화면</p>"></iframe>',
      );
      assert.ok(!(await read()).elements.some((row) => "value" in row));
    } finally {
      await browser.close();
    }
  },
);
