import assert from "node:assert/strict";
import { test } from "node:test";
import {
  asksTakeOver,
  bandLabel,
  blocksInput,
  holdBand,
} from "../../src/lib/screen-hold.ts";

const none = { human: false, approved: false };
const chat = "11111111-1111-1111-1111-111111111111";
const card = "22222222-2222-2222-2222-222222222222";

test("owner 가 비서면 에이전트 띠에 일 이름과 대화가 붙고 보기 전용이며 누르면 직접 할지 묻는다", () => {
  const band = holdBand(
    {
      owner: "AGENT",
      human: null,
      work: { label: "깃허브 이슈 등록", conversationId: chat, handoffId: null },
      more: 0,
    },
    none,
    false,
  );
  assert.deepEqual(band, {
    kind: "agent",
    label: "깃허브 이슈 등록",
    conversationId: chat,
    handoffId: null,
    more: 0,
  });
  assert.equal(blocksInput(band), true);
  assert.equal(asksTakeOver(band), true);
});

test("아무도 쓰지 않으면 보기 전용 띠이고 누르면 직접 할지 묻는다", () => {
  const band = holdBand({ owner: "NONE", human: null, work: null, more: 0 }, none, false);
  assert.equal(band?.kind, "idle");
  assert.equal(blocksInput(band), true);
  assert.equal(asksTakeOver(band), true);
});

test("승인한 작업을 마무리하는 중이면 보기 전용이지만 직접 할지 묻지 않는다", () => {
  const band = holdBand(
    { owner: "APPROVED", work: { label: "결제", conversationId: null } },
    none,
    false,
  );
  assert.equal(band?.kind, "approved");
  assert.equal(band?.label, "결제");
  assert.equal(blocksInput(band), true);
  assert.equal(asksTakeOver(band), false);
});

test("가져온 차례와 부탁받은 차례는 입력이 가고, 부탁받은 차례는 카드 번호와 남은 카드 수를 이름 뒤에 붙인다", () => {
  const taken = holdBand({ owner: "HUMAN", human: "TAKEN" }, none, false);
  assert.equal(taken?.kind, "taken");
  assert.equal(blocksInput(taken), false);

  const handed = holdBand(
    {
      owner: "HUMAN",
      human: "HANDED",
      work: { label: "쿠팡 로그인", conversationId: chat, handoffId: card },
      more: 1,
    },
    none,
    false,
  );
  assert.equal(handed?.kind, "handed");
  assert.equal(handed?.handoffId, card);
  assert.equal(blocksInput(handed), false);
  assert.equal(bandLabel(handed!), "쿠팡 로그인 외 1건");
});

test("옛 서버라 owner 가 없으면 hold 와 지금 탭의 agent 로 띠를 고르고, 아무도 쓰지 않으면 띠가 없다", () => {
  assert.equal(holdBand(null, { human: true, approved: false }, false)?.kind, "taken");
  assert.equal(holdBand(null, none, true)?.kind, "agent");
  assert.equal(holdBand(null, { human: false, approved: true }, true)?.kind, "approved");
  assert.equal(holdBand(null, none, false), null);
  assert.equal(blocksInput(null), false);
});
