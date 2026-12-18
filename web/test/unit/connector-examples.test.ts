import assert from "node:assert/strict";
import test from "node:test";
import {
  exampleAction,
  examplesByConnector,
  examplesFor,
  examplesHeading,
} from "../../src/lib/connector-examples.ts";
import type { UseCaseCard } from "../../src/lib/use-cases.ts";

const card = (connectorId: string | null, id: string): UseCaseCard => ({
  connectorId,
  connectorTitle: connectorId,
  id,
  title: id,
  prompt: `${id} 해 줘`,
  description: null,
  category: null,
  icon: null,
  steps: [],
});

test("서비스마다 위 묶음을 먼저, 아래 묶음을 뒤에 두고 응답 순서대로 묶으며 플러그인이 필요 없는 템플릿은 뺀다", () => {
  const grouped = examplesByConnector({
    available: [card("gmail", "a"), card(null, "general"), card("gmail", "b")],
    connectable: [card("gmail", "c"), card("shop", "d")],
  });
  assert.deepEqual(
    grouped.get("gmail")?.map((e) => [e.card.id, e.available]),
    [
      ["a", true],
      ["b", true],
      ["c", false],
    ],
  );
  assert.deepEqual(
    grouped.get("shop")?.map((e) => e.card.id),
    ["d"],
  );
  assert.equal(grouped.size, 2);
});

test("템플릿 묶음을 읽지 못했거나 지금 연결할 수 없는 서비스는 예시가 없다", () => {
  const grouped = examplesByConnector({
    available: [],
    connectable: [card("shop", "d")],
  });
  assert.deepEqual(examplesFor(null, { id: "shop", available: true }), []);
  assert.deepEqual(examplesFor(grouped, { id: "shop", available: false }), []);
  assert.equal(examplesFor(grouped, { id: "shop", available: true }).length, 1);
  assert.deepEqual(examplesFor(grouped, { id: "none", available: true }), []);
});

test("머리 글은 연결 안 됨이면 연결하면 할 수 있는 일, 그 밖이면 이 연결로 할 수 있는 일이다", () => {
  assert.equal(examplesHeading("DISCONNECTED"), "연결하면 할 수 있는 일");
  assert.equal(examplesHeading("READY"), "이 연결로 할 수 있는 일");
  assert.equal(examplesHeading("NEEDS_RECONNECT"), "이 연결로 할 수 있는 일");
});

test("상세 창 단추는 맡길 수 있으면 시작하기, 연결 안 됨이면 연결하기, 연결했지만 아직이면 안내만이다", () => {
  const ready = { card: card("gmail", "a"), available: true };
  const waiting = { card: card("gmail", "c"), available: false };
  assert.equal(exampleAction(ready, "READY"), "start");
  assert.equal(exampleAction(waiting, "DISCONNECTED"), "connect");
  assert.equal(exampleAction(waiting, "NEEDS_RECONNECT"), "wait");
  assert.equal(exampleAction(waiting, "READY"), "wait");
});

test("화면을 연 뒤 끊었거나 끊기가 멈춰 위 묶음의 옛 값이 남아도 연결됨이 아니면 시작하기를 내지 않는다", () => {
  const stale = { card: card("gmail", "a"), available: true };
  assert.equal(exampleAction(stale, "DISCONNECTED"), "connect");
  assert.equal(exampleAction(stale, "PENDING"), "wait");
  assert.equal(exampleAction(stale, "NEEDS_RECONNECT"), "wait");
});
