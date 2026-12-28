import assert from "node:assert/strict";
import { test } from "node:test";
import type { NavigationRequest } from "../../service/act/document-guard.ts";
import {
  FollowedFrames,
  KeptFrames,
} from "../../service/act/followed-frames.ts";
import { until } from "../support/live-browser.ts";

const post = (frameId: string) =>
  ({ frameId, method: "POST" }) as NavigationRequest;
const start = {
  frameId: "a",
  disposition: "currentTab",
  url: "https://a.test",
};

/** 화면 a 가 아직 뜨는 중인 누르기를 넘겨받은 감시다. */
function watched(keep: number) {
  const followed = new FollowedFrames(
    "top",
    (_, sending) => sending,
    true,
    false,
  );
  followed.event("Page.frameRequestedNavigation", start);
  followed.event("Page.frameStartedLoading", { frameId: "a" });
  const kept = new KeptFrames(keep);
  let ended = 0;
  kept.ended = () => void ended++;
  kept.take(followed);
  assert.equal(kept.loading, true);
  assert.equal(kept.allows(post("a")), true);
  return { kept, ended: () => ended };
}

test("화면이 다 뜨고 조용해지거나 사라지거나 최상위 문서가 옮겨 가면 감시를 끝낸다", async () => {
  for (const [method, params] of [
    ["Page.frameStoppedLoading", { frameId: "a" }],
    ["Page.frameDetached", { frameId: "a", reason: "remove" }],
    ["Page.frameNavigated", { frame: { id: "top" } }],
  ] as const) {
    const { kept, ended } = watched(60_000);
    kept.event("Page.frameDetached", { frameId: "a", reason: "swap" }, "top");
    assert.equal(kept.holds("a"), true);
    kept.event(method, params, "top");
    await until(async () => !kept.active, 5_000, method);
    assert.equal(ended(), 1, method);
  }
});

test("상한이 지나면 풀지 않고 전송을 막은 채로 두고, 다음 조작이나 사람이 다루면 끝낸다", async () => {
  const sealed = async () => {
    const each = watched(400);
    await until(async () => !each.kept.loading);
    assert.equal(each.kept.holds("a"), true);
    assert.equal(each.kept.allows(post("a")), false);
    return each;
  };
  const released = await sealed();
  released.kept.release();
  assert.equal(released.kept.allows(post("a")), true);
  assert.equal(released.ended(), 1);
  // 막아 둔 뒤에 다 떴으면 다음 조작이 다룰 때 끝난다. 아직이면 상한을 다시 센다
  const renewed = await sealed();
  renewed.kept.renew("b");
  assert.equal(renewed.kept.allows(post("a")), false);
  renewed.kept.renew("a");
  assert.equal(renewed.kept.allows(post("a")), true);
  await until(async () => !renewed.kept.loading);
  assert.equal(renewed.kept.allows(post("a")), false);
  renewed.kept.event("Page.frameStoppedLoading", { frameId: "a" }, "top");
  assert.equal(renewed.kept.holds("a"), true);
  renewed.kept.renew("a");
  await until(async () => !renewed.kept.active);
  // 연결이 끊기면 끝났는지 알 수 없다
  const lost = watched(60_000);
  lost.kept.lost();
  assert.equal(lost.kept.allows(post("a")), false);
});
