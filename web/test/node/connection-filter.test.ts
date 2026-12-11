import assert from "node:assert/strict";
import test from "node:test";
import {
  connectionFilterHref,
  connectionFilterOf,
  connectRequestText,
  deletedLoginsShown,
  pluginShown,
  savedLoginsShown,
} from "../../src/lib/connection-filter.ts";

test("주소의 filter 는 connected 와 not_connected 만 읽고 모르는 값과 여러 값은 전체로 읽는다", () => {
  assert.equal(connectionFilterOf("connected"), "connected");
  assert.equal(connectionFilterOf("not_connected"), "not_connected");
  assert.equal(connectionFilterOf(undefined), null);
  assert.equal(connectionFilterOf("all"), null);
  assert.equal(connectionFilterOf(["connected", "connected"]), null);
});

test("필터 주소는 전체면 검색어가 없고 나머지는 filter 값을 남긴다", () => {
  assert.equal(connectionFilterHref(null), "/connections");
  assert.equal(
    connectionFilterHref("connected"),
    "/connections?filter=connected",
  );
});

test("연결함은 확인 대기와 다시 연결 필요까지 연결이 있는 플러그인을 모두 보인다", () => {
  for (const myStatus of [
    "READY",
    "PENDING_VERIFICATION",
    "NEEDS_RECONNECT",
  ] as const)
    assert.equal(
      pluginShown("connected", { myStatus, available: true }),
      true,
      myStatus,
    );
  assert.equal(
    pluginShown("connected", { myStatus: "DISCONNECTED", available: true }),
    false,
  );
});

test("연결 안 함은 연결할 수 있는데 아직 연결하지 않은 플러그인만 보이고 쓸 수 없는 것은 뺀다", () => {
  assert.equal(
    pluginShown("not_connected", { myStatus: "DISCONNECTED", available: true }),
    true,
  );
  assert.equal(
    pluginShown("not_connected", {
      myStatus: "DISCONNECTED",
      available: false,
    }),
    false,
  );
  assert.equal(
    pluginShown("not_connected", { myStatus: "READY", available: true }),
    false,
  );
});

test("전체는 모든 플러그인을 보인다", () => {
  assert.equal(
    pluginShown(null, { myStatus: "DISCONNECTED", available: false }),
    true,
  );
});

test("저장한 로그인은 연결 안 함에서만 빠지고, 지운 로그인의 기록은 전체에서만 보인다", () => {
  assert.equal(savedLoginsShown(null), true);
  assert.equal(savedLoginsShown("connected"), true);
  assert.equal(savedLoginsShown("not_connected"), false);
  assert.equal(deletedLoginsShown(null), true);
  assert.equal(deletedLoginsShown("connected"), false);
  assert.equal(deletedLoginsShown("not_connected"), false);
});

test("연결하기가 대화에 보내는 글은 서비스 이름 뒤에 연결해 줘를 붙인다", () => {
  assert.equal(connectRequestText("Gmail"), "Gmail 연결해 줘");
});
