import { readFileSync } from "node:fs";
import type { ServerResponse } from "node:http";
import type { Run } from "./state.ts";

const contract = readFileSync(
  new URL("../../../hermes/tests/hermes_contract.py", import.meta.url),
  "utf8",
);
const version = /^HERMES_VERSION = "([^"]+)"$/m.exec(contract)?.[1];
if (version === undefined) throw new Error("Hermes 계약의 버전을 읽을 수 없다");
export const HERMES_VERSION = version;

/** TS와 Java가 같은 버전의 합성 wire를 읽는다. 없는 버전으로 바꾸면 바로 실패한다. */
export function wireFixture(name: string): string {
  return readFileSync(
    new URL(
      `../../../backend/core/src/testFixtures/resources/hermes/${HERMES_VERSION}/${name}.sse`,
      import.meta.url,
    ),
    "utf8",
  );
}

export function wireEvents(wire: string): Record<string, unknown>[] {
  return wire
    .split("\n")
    .filter((line) => line.startsWith("data:"))
    .map(
      (line) =>
        JSON.parse(line.slice(5).trimStart()) as Record<string, unknown>,
    );
}

// 전송 계층이 끼우는 replay.truncated는 events 표본에 없고 unknown 표본에서 가져온다.
const templates = new Map(
  [
    ...wireEvents(wireFixture("unknown")),
    ...wireEvents(wireFixture("events")),
  ].map((payload) => [payload.event, payload]),
);

const sequenced = wireEvents(wireFixture("events")).some(
  (payload) => "seq" in payload,
);

/** 버전별 칸은 공유 표본에서 가져오고 실행 식별자와 종료 결과는 실제 대역 상태에서 붙인다. */
export function eventEnvelope(
  run: Pick<Run, "run_id" | "output" | "usage" | "runtime" | "pending_steer">,
  fields: Record<string, unknown>,
  sequence = 0,
): Record<string, unknown> {
  const template = templates.get(fields.event);
  if (template === undefined)
    throw new Error(`${HERMES_VERSION}의 사건 표본이 없다: ${fields.event}`);
  const fixedFields: Record<string, string[]> = {
    "tool.started": ["preview"],
    "tool.completed": ["duration", "error", "preview"],
    "message.interim": ["already_streamed"],
    "run.completed": ["completed", "partial", "interrupted"],
    "run.interrupted": ["error"],
    "run.steered": ["accepted"],
  };
  const defaults = Object.fromEntries(
    (fixedFields[String(fields.event)] ?? []).map((name) => [
      name,
      template[name],
    ]),
  );
  const required =
    fields.event === "message.delta"
      ? "delta"
      : ["message.interim", "reasoning.available"].includes(
            String(fields.event),
          )
        ? "text"
        : ["tool.started", "tool.completed"].includes(String(fields.event))
          ? "tool"
          : undefined;
  if (required !== undefined && typeof fields[required] !== "string") {
    throw new Error(`${fields.event}의 내용 칸이 없다: ${required}`);
  }
  const {
    event,
    run_id: _scriptedRunId,
    timestamp,
    seq: _scriptedSequence,
    ...specific
  } = fields;
  const envelope = {
    event,
    run_id: run.run_id,
    timestamp: timestamp ?? Date.now() / 1000,
  };
  const payload: Record<string, unknown> =
    fields.event === "approval.request"
      ? { ...specific, ...envelope, ...defaults }
      : { ...envelope, ...defaults, ...specific };
  if (fields.event === "run.completed") {
    payload.output = fields.output ?? run.output;
    payload.usage = fields.usage ?? run.usage;
    payload.runtime = fields.runtime ?? run.runtime;
  }
  // 넣지 못한 steer 글은 실행 조회와 같이 완료와 중지의 종료 사건에도 온다.
  if (
    (fields.event === "run.completed" || fields.event === "run.cancelled") &&
    run.pending_steer !== undefined
  ) {
    payload.pending_steer = run.pending_steer;
  }
  // 기준 버전이 callback 뒤의 SSE transport에서 seq를 덧붙이는지는 공유 표본이 갖는다.
  if (sequenced && fields.event !== "replay.truncated") payload.seq = sequence;
  return payload;
}

export function runEventWriter(
  response: ServerResponse,
  run: Pick<Run, "run_id" | "output" | "usage" | "runtime" | "pending_steer">,
) {
  let sequence = 0;
  return (fields: Record<string, unknown>): Record<string, unknown> => {
    const payload = eventEnvelope(run, fields, sequence);
    const prefix = payload.seq === undefined ? "" : `id: ${payload.seq}\n`;
    if (payload.seq !== undefined) sequence++;
    response.write(`${prefix}data: ${JSON.stringify(payload)}\n\n`);
    return payload;
  };
}
