import assert from "node:assert/strict";
import { test } from "node:test";
import {
  safeSimpleAuthCardState,
  simpleAuthApprovalLine,
  simpleAuthApprovalText,
  simpleAuthDoneLine,
  simpleAuthErrorMessage,
  simpleAuthExpiredText,
  simpleAuthFieldName,
  simpleAuthKeepText,
  simpleAuthSaveBlocked,
} from "../../src/lib/handoff-simple-auth.ts";

const FORM = {
  site: "gov.kr",
  siteName: "정부24",
  step: "FORM",
  apps: [{ id: "a1", name: "네이버" }],
  fields: [
    {
      kind: "name",
      label: "이름",
      secret: false,
      options: [],
      saving: true,
      onceOptions: [],
    },
    {
      kind: "rrn_back",
      label: "",
      secret: false,
      options: [],
      saving: false,
      onceOptions: [],
    },
    {
      kind: "carrier",
      label: "통신사",
      secret: false,
      options: ["SKT", "KT"],
      saving: false,
      onceOptions: [],
    },
  ],
  saved: false,
  saving: true,
};

test("간편인증 카드 응답을 계약대로 읽고 주민등록번호 뒷자리 칸은 서버 값과 상관없이 가린다", () => {
  /** 서버가 secret 을 거짓으로 보내도 주민등록번호 뒷자리가 보이는 글자 칸으로 그려지면 깨진다(스펙 REQ16). */
  const state = safeSimpleAuthCardState(FORM);
  assert.ok(state);
  assert.equal(state.app, null);
  assert.equal(state.notice, null);
  assert.equal(state.tab, null);
  assert.equal(state.fields[1].secret, true);
  assert.deepEqual(state.fields[2].options, ["SKT", "KT"]);
});

test("모양이 틀린 간편인증 카드 응답은 버린다", () => {
  /** 모르는 단계, 칸 종류, 안내 코드, 탭 모양을 받아 그리면 깨진다. */
  assert.equal(safeSimpleAuthCardState({ ...FORM, step: "WAIT" }), null);
  assert.equal(
    safeSimpleAuthCardState({
      ...FORM,
      fields: [{ ...FORM.fields[0], kind: "password" }],
    }),
    null,
  );
  assert.equal(safeSimpleAuthCardState({ ...FORM, notice: "wrong" }), null);
  assert.equal(safeSimpleAuthCardState({ ...FORM, tab: "../x" }), null);
  assert.equal(
    safeSimpleAuthCardState({ ...FORM, apps: [{ id: "", name: "x" }] }),
    null,
  );
  assert.equal(safeSimpleAuthCardState({ ...FORM, saved: "yes" }), null);
  assert.equal(safeSimpleAuthCardState({ ...FORM, saving: undefined }), null);
  assert.equal(safeSimpleAuthCardState(null), null);
});

test("승인 기다림 문구는 화면의 앱 이름에 「앱」 을 한 번만 붙인다", () => {
  /** 「네이버 앱 앱」 처럼 두 번 붙거나 앱을 모를 때 빈 이름이 보이면 깨진다. */
  assert.equal(
    simpleAuthApprovalText("네이버"),
    "휴대폰의 네이버 앱에서 승인해 주세요",
  );
  assert.equal(
    simpleAuthApprovalText("카카오톡 앱"),
    "휴대폰의 카카오톡 앱에서 승인해 주세요",
  );
  assert.equal(
    simpleAuthApprovalText(null),
    "휴대폰의 인증 앱에서 승인해 주세요",
  );
});

test("요청이 갔는지 모르는 카드는 요청했거나 마쳤거나 승인을 못 받았다고 하지 않고 휴대폰을 먼저 보라고 한다", () => {
  /** 갔는지 모르는데 승인만 하면 된다거나 마쳤다고 보이면 깨진다. 모르는 안내로 보고 응답을 버려도 깨진다. */
  const state = safeSimpleAuthCardState({
    ...FORM,
    step: "APPROVAL",
    app: "네이버",
    notice: "unsure",
  });
  assert.ok(state);
  const waiting = simpleAuthApprovalLine(state);
  assert.match(waiting.title, /확인하지 못했어요/);
  assert.match(waiting.sub, /휴대폰/);
  const done = simpleAuthDoneLine({ ...state, step: "DONE" }, "정부24");
  assert.doesNotMatch(done.title + done.sub, /마쳤어요/);
  assert.match(done.sub, /비서가/);
  assert.match(simpleAuthExpiredText(state), /휴대폰을 먼저 확인/);
  assert.match(
    simpleAuthExpiredText({ ...state, notice: "expired" }),
    /승인을 받지 못했어요/,
  );
});

test("사이트가 요청을 받지 않은 카드는 마쳤다고 하지 않고 비서가 까닭을 보고 이어 간다고 한다", () => {
  /** 요청이 나가지 않았는데 마쳤다거나 휴대폰을 보라고 하면 깨진다. 모르는 안내로 보고 응답을 버려도 깨진다. */
  const state = safeSimpleAuthCardState({
    ...FORM,
    step: "DONE",
    app: "네이버",
    notice: "refused",
  });
  assert.ok(state);
  const done = simpleAuthDoneLine(state, "정부24");
  assert.match(done.title, /나가지 않았어요/);
  assert.match(done.sub, /비서가/);
  assert.doesNotMatch(done.title + done.sub, /마쳤어요|휴대폰/);
});

test("저장만 하는 카드가 끝나면 간편인증을 마쳤다고 하지 않고 본인 정보를 저장했다고 한다", () => {
  /** 인증을 요청하지 않은 카드가 인증을 마친 것처럼 보이면 깨진다. */
  const state = safeSimpleAuthCardState({
    ...FORM,
    step: "DONE",
    notice: "saved",
    savesOnly: true,
  });
  assert.ok(state);
  const done = simpleAuthDoneLine(state, "예매 사이트");
  assert.match(done.title, /본인 정보를 저장했어요/);
  assert.match(done.sub, /결제/);
  assert.doesNotMatch(done.title + done.sub, /인증/);
});

test("칸 이름표가 비면 칸 종류의 이름을 쓰고, 끝난 안내와 오류 문구는 코드로 정한다", () => {
  /** 이름표 없는 칸이 빈 이름으로 그려지거나 저장 결과 안내가 틀리면 깨진다. */
  const state = safeSimpleAuthCardState(FORM);
  assert.ok(state);
  assert.equal(simpleAuthFieldName(state.fields[1]), "주민등록번호 뒷자리");
  assert.equal(simpleAuthFieldName(state.fields[0]), "이름");
  assert.match(
    simpleAuthDoneLine({ ...state, step: "DONE", notice: "saved" }, "정부24")
      .sub,
    /저장했어요/,
  );
  assert.match(
    simpleAuthDoneLine(
      { ...state, step: "DONE", notice: "save_unavailable" },
      "정부24",
    ).sub,
    /저장할 수 없어요/,
  );
  assert.equal(
    simpleAuthErrorMessage("SOMETHING"),
    simpleAuthErrorMessage("INTERNAL_ERROR"),
  );
});

test("카드의 저장 안내는 모든 사이트에 다시 쓴다고 알리고, 저장하지 않는 칸은 저장한다고 하지 않는다", () => {
  /** 스위치를 껐는데 저장한다고 하거나, 서버가 저장하지 않는 칸을 저장한다고 읽히면 깨진다(스펙 REQ16, REQ17). */
  const state = safeSimpleAuthCardState(FORM);
  assert.ok(state);
  const kept = simpleAuthKeepText(state, {});
  assert.match(kept, /어느 사이트의 본인 확인에든 다시 써요/);
  assert.match(kept, /내 프로필에서 끄거나 지울 수 있어요/);
  assert.match(kept, /주민등록번호 뒷자리는 저장하지 않아요/);
  assert.match(kept, /통신사는 .*이번에만 써요/);
  const once = "넣은 정보는 이번 인증에만 쓰고 저장하지 않아요.";
  assert.equal(simpleAuthKeepText({ ...state, saving: false }, {}), once);
  const [, secret, carrier] = state.fields;
  for (const field of [secret, carrier])
    assert.equal(
      simpleAuthKeepText({ ...state, apps: [], fields: [field] }, {}),
      once,
    );
});

test("저장만 하는 카드는 저장이 꺼져 있으면 이번에만 쓴다고 하지 않고 저장을 켜라고 알린다", () => {
  /** 저장할 수 없는데 이번 인증에만 쓴다고 하거나, 저장 실패를 인증 요청 실패로 알리면 깨진다. */
  const state = safeSimpleAuthCardState({
    ...FORM,
    apps: [],
    saving: false,
    savesOnly: true,
  });
  assert.ok(state);
  assert.equal(simpleAuthSaveBlocked(state), true);
  assert.match(simpleAuthKeepText(state, {}), /내 프로필에서 .*저장이 켜져/);
  assert.doesNotMatch(simpleAuthKeepText(state, {}), /이번 인증에만/);
  assert.equal(simpleAuthSaveBlocked({ ...state, saving: true }), false);
  assert.equal(simpleAuthSaveBlocked({ ...state, savesOnly: false }), false);
  assert.match(
    simpleAuthErrorMessage("MEMORY_ENCRYPTION_UNAVAILABLE"),
    /저장할 수 없어요/,
  );
});

test("알뜰폰을 따로 고를 수 있는 화면에서는 고른 통신사에 따라 저장 안내가 바뀐다", () => {
  /** 통신사를 알 수 없는 「알뜰폰」 을 골랐는데 저장한다고 하거나, SKT 를 골랐는데 이번에만 쓴다고 하면 깨진다. */
  const state = safeSimpleAuthCardState({
    ...FORM,
    apps: [],
    fields: [
      {
        ...FORM.fields[2],
        options: ["SKT", "KT", "LG U+", "알뜰폰"],
        saving: true,
        onceOptions: ["알뜰폰"],
      },
    ],
  });
  assert.ok(state);
  assert.match(simpleAuthKeepText(state, { carrier: "SKT" }), /다시 써요/);
  assert.match(
    simpleAuthKeepText(state, { carrier: "알뜰폰" }),
    /저장하지 않아요/,
  );
});
