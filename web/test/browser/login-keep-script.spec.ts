import { expect, test, type Page } from "@playwright/test";
import { loginScreenSources } from "./login-script-sources.ts";

/**
 * 로그인 유지 선택을 읽고 켜는 두 화면 식을 같은 실제 Chrome 검사로 비교한다.
 * 숨은 체크 상자도 보이는 label 로 요약에 들고, 켜짐과 동의 낱말 확인 재료가 그 요소 범위만 읽히는지 본다
 * (docs/features/browser/login-keep/design.md 의 「화면 요약」). 서버를 부르지 않는다.
 */

type Element = {
  n: number;
  tag: string;
  type: string;
  role: string;
  label: string;
  name: string;
  id: string;
  autocomplete: string;
};

type Digest = { timeOrigin: number; elements: Element[] };

type Kept = {
  ok: boolean;
  checked?: boolean;
  x?: number;
  y?: number;
  consent?: string;
};

function command(order: Record<string, unknown>) {
  return order;
}

for (const source of loginScreenSources) {
  async function digest(page: Page) {
    return (await source.evaluate(page, command({ op: "digest" }))) as Digest;
  }

  function find(read: Digest, label: string) {
    const found = read.elements.find((each) => each.label === label);
    if (!found) throw new Error(`요약에 ${label} 요소가 없다`);
    return found;
  }

  async function keep(
    page: Page,
    read: Digest,
    element: Element,
    op = "keep",
    dialog = false,
  ) {
    return (await source.evaluate(
      page,
      command({
        op,
        origin: read.timeOrigin,
        n: element.n,
        tag: element.tag,
        label: element.label,
        type: element.type,
        name: element.name,
        id: element.id,
        autocomplete: element.autocomplete,
        dialog,
      }),
    )) as Kept;
  }

  test(`[${source.name}] 숨은 체크 상자는 보이는 label 로 요약에 들고, 누를 좌표는 label 이며 누르면 켜진다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<style>.sr{position:absolute;appearance:none;opacity:0;width:0;height:0;margin:0;padding:0;border:0}</style>
    <input aria-label="아이디"><input type="password" aria-label="비밀번호">
    <input type="checkbox" id="keep" class="sr"><label for="keep">로그인 상태 유지</label>
    <input type="checkbox" id="gone" class="sr"><button>로그인</button>`);
    const read = await digest(page);
    const box = find(read, "로그인 상태 유지");

    expect(box.type).toBe("checkbox");
    expect(read.elements.map((each) => each.label)).not.toContain("");
    const kept = await keep(page, read, box);

    expect(kept.ok).toBe(true);
    expect(kept.checked).toBe(false);
    expect(kept.consent).toBe("로그인 상태 유지");
    await page.mouse.click(kept.x!, kept.y!);
    expect(await page.locator("#keep").isChecked()).toBe(true);
    expect((await keep(page, read, box)).checked).toBe(true);
  });

  test(`[${source.name}] 이미 켜진 체크 상자와 켜진 스위치는 좌표 없이 켜짐으로 답한다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<label><input type="checkbox" checked> 로그인 유지</label>
    <div role="switch" aria-checked="true" aria-label="자동 로그인" tabindex="0" style="width:40px;height:20px"></div>`);
    const read = await digest(page);

    const box = await keep(page, read, find(read, "로그인 유지"));
    const toggle = await keep(page, read, find(read, "자동 로그인"));

    expect(box).toMatchObject({ ok: true, checked: true });
    expect(box.x).toBeUndefined();
    expect(toggle).toMatchObject({ ok: true, checked: true });
  });

  test(`[${source.name}] 꺼진 스위치는 누를 좌표를 주고, 서명이 다른 요소에는 답하지 않는다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<div role="switch" aria-checked="false" aria-label="자동 로그인" style="width:40px;height:20px"></div>`,
    );
    const read = await digest(page);
    const toggle = find(read, "자동 로그인");

    const kept = await keep(page, read, toggle);

    expect(kept).toMatchObject({ ok: true, checked: false });
    expect(kept.x).toBeGreaterThan(0);
    expect(
      (await keep(page, read, { ...toggle, label: "다른 스위치" })).ok,
    ).toBe(false);
  });

  test(`[${source.name}] 아이디 저장과 마케팅 동의 체크 상자는 각자 자기 글만 동의 재료로 읽는다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<form><input aria-label="아이디"><input type="password" aria-label="비밀번호">
    <label><input type="checkbox"> 아이디 저장</label>
    <label><input type="checkbox"> 로그인 유지</label>
    <label><input type="checkbox"> 마케팅 정보 수신 동의</label><button>로그인</button></form>`);
    const read = await digest(page);

    const save = await keep(page, read, find(read, "아이디 저장"));
    const stay = await keep(page, read, find(read, "로그인 유지"));
    const marketing = await keep(
      page,
      read,
      find(read, "마케팅 정보 수신 동의"),
    );

    expect(save.consent).toBe("아이디 저장");
    expect(stay.consent).toBe("로그인 유지");
    expect(marketing.consent).toBe("마케팅 정보 수신 동의");
  });

  test(`[${source.name}] 모달 로그인 창의 유지 체크는 대화 상자 글을 읽지 않고, 유지 질문 단추는 대화 상자 글 전체를 읽는다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<div role="dialog" aria-modal="true">
      <p>광고성 정보 수신에 동의합니다</p>
      <label><input type="checkbox"> 로그인 상태 유지</label>
      <button>확인</button>
    </div>`);
    const read = await digest(page);

    const box = await keep(page, read, find(read, "로그인 상태 유지"));
    const ask = await keep(page, read, find(read, "확인"), "keep", true);

    expect(box.consent).toBe("로그인 상태 유지");
    expect(ask.consent).toContain("광고성 정보 수신에 동의합니다");
    expect(ask.consent).toContain("로그인 상태 유지");
  });

  test(`[${source.name}] 유지 질문 단추가 글을 value 에 둔 input 이면 그 value 를 동의 낱말 확인 재료로 읽는다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<input type="submit" value="약관에 동의하고 로그인 유지">`,
    );
    const read = await digest(page);
    const ask = await keep(
      page,
      read,
      find(read, "약관에 동의하고 로그인 유지"),
      "keep",
      true,
    );

    expect(ask.ok).toBe(true);
    expect(ask.consent).toBe("약관에 동의하고 로그인 유지");
  });

  test(`[${source.name}] markKeep 은 같은 요소에만 켰다는 표시를 남긴다 @both`, async ({
    page,
  }) => {
    await page.setContent(
      `<label><input type="checkbox" id="k"> 로그인 상태 유지</label>`,
    );
    const read = await digest(page);
    const box = find(read, "로그인 상태 유지");

    expect((await keep(page, read, box, "markKeep")).ok).toBe(true);
    expect(await page.locator("#k").getAttribute("data-fos-keep")).toBe("");
    expect(
      (await keep(page, read, { ...box, n: box.n + 5 }, "markKeep")).ok,
    ).toBe(false);
  });
}
