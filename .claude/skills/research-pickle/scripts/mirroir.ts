#!/usr/bin/env node
// mirroir-mcp 를 stdio MCP 로 띄워 iPhone 미러링을 조작한다. research-pickle 스킬의 1단계가 mirror.ts 로 안 넘어가는 화면에 쓴다.
//
// 사용법: node .claude/skills/research-pickle/scripts/mirroir.ts <명령> [인자] [--app <이름>]
//   call <도구> <JSON 인자> [<도구> <JSON 인자> ...]
//       mirroir-mcp 도구를 한 프로세스 안에서 차례로 부르고 글자 응답을 보인다. 이미지는 [image] 로만 표시한다
//   text <최대 화면 수> --swipe <x>,<시작 y>,<끝 y> --area <위 y>,<아래 y> [--duration <ms>] [--settle <ms>]
//       화면 글자를 OCR 로 읽고 쓸기를 되풀이한다. 화면마다 글자만 .orch/previews/<앱>/text-<시각>/NNNN.txt 에 두고,
//       겹친 줄을 지워 이은 글을 all.txt 에 둔다. --area 밖의 글자(위 머리 막대, 아래 입력 막대)는 빼고 비교한다
//       같은 화면이 3번 이어지면 끝에 닿은 것으로 보고 멈춘다(기본 duration 280, settle 250)
//   record <쓸기 횟수> --swipe <x>,<시작 y>,<끝 y> [--duration <ms>] [--gap <ms>]
//       (실측 전 후보) 화면 녹화를 켠 채 멈추지 않고 쓸고, 녹화를 끈 뒤 .mov 경로를 보인다(기본 gap 400)
//   ocr <이미지 폴더>
//       (실측 전 후보) 폴더의 jpg, png 마다 mirroir-mcp recognize-text 로 글자를 읽어 같은 이름의 .txt 로 둔다
//
// 쓸기 방향: 시작 y 보다 끝 y 가 크면 손가락이 아래로 움직여 위쪽(예전) 내용이 나온다.
// 빠진 곳 찾기: 앞 화면에서 넘기는 쪽 가장자리 줄(위로 넘기면 맨 위 줄)이 새 화면에 없으면 빠진 곳이다.
//   그 자리는 반 걸음 되돌려 다시 읽고, 그래도 겹치지 않으면 all.txt 에 "--- 빠졌을 수 있음 ---" 을 넣는다.
// 실측(2026-12-06, Pickle 기본 채팅): CGEvent 휠과 빠른 쓸기는 움직이지 않았고 이 도구의 swipe(260~300ms)는 넘어갔다.
//   화면 한 장을 넘기면 중간이 빠졌고 반 장(y 235 에서 560)이 맞았다. 대기는 250ms, 글자 읽기는 화면당 약 2초였다.
// mirroir-mcp 는 npx -y mirroir-mcp 로 받아 이 프로세스의 자식으로만 띄운다. Claude 설정에 MCP 서버로 등록하지 않는다.
// 입력 때 미러링 창이 앞으로 나온다. 사용자가 맥을 쓰지 않을 때 돌린다.
//
// 종료 코드: 0 성공, 1 실행 실패(mirroir-mcp, 도구 오류), 2 사용법 오류.
import { spawn, spawnSync, type ChildProcessWithoutNullStreams } from "node:child_process";
import { mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { createInterface } from "node:readline";
import { fileURLToPath } from "node:url";

const SCRIPT_DIR = dirname(fileURLToPath(import.meta.url));
const NAME = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
const GAP_MARK = "--- 빠졌을 수 있음 ---";

class UsageError extends Error {}

type Content = { type: string; text?: string };
type ToolResult = { content?: Content[]; isError?: boolean };

/** mirroir-mcp 를 stdio 로 띄우고 JSON-RPC 요청을 하나씩 보낸다. */
class Mirroir {
  private readonly child: ChildProcessWithoutNullStreams;
  private readonly waiting = new Map<number, (value: { result?: unknown; error?: { message?: string } }) => void>();
  private nextId = 0;

  constructor() {
    // 홈 아래 저장소에서 띄우면 npx 가 저장소의 package.json 을 읽으므로 임시 폴더에서 띄운다
    this.child = spawn("npx", ["-y", "mirroir-mcp", "--dangerously-skip-permissions"], { cwd: "/tmp", stdio: ["pipe", "pipe", "pipe"] });
    this.child.stderr.resume();
    // 자식이 응답 없이 죽으면 기다리던 요청을 모두 실패시킨다. 그러지 않으면 결과 없이 종료 코드 0 으로 끝난다
    const failAll = (reason: string) => {
      for (const settle of [...this.waiting.values()]) settle({ error: { message: reason } });
    };
    this.child.on("error", (error) => failAll(`mirroir-mcp 를 띄우지 못했다: ${error.message}`));
    this.child.on("close", (code, signal) => failAll(`mirroir-mcp 가 응답 없이 끝났다(종료 코드 ${code ?? signal})`));
    this.child.stdin.on("error", (error) => failAll(`mirroir-mcp 에 요청을 보내지 못했다: ${error.message}`));
    createInterface({ input: this.child.stdout }).on("line", (line) => {
      let message: { id?: number; result?: unknown; error?: { message?: string } };
      try {
        message = JSON.parse(line);
      } catch {
        return;
      }
      if (message.id !== undefined) this.waiting.get(message.id)?.(message);
    });
  }

  private request(method: string, params: unknown): Promise<unknown> {
    const id = ++this.nextId;
    return new Promise((resolve, reject) => {
      this.waiting.set(id, (message) => {
        this.waiting.delete(id);
        if (message.error) reject(new Error(`${method} 실패: ${message.error.message ?? JSON.stringify(message.error)}`));
        else resolve(message.result);
      });
      this.child.stdin.write(`${JSON.stringify({ jsonrpc: "2.0", id, method, params })}\n`);
    });
  }

  async start(): Promise<void> {
    await this.request("initialize", { protocolVersion: "2024-11-05", capabilities: {}, clientInfo: { name: "research-pickle", version: "0" } });
    this.child.stdin.write(`${JSON.stringify({ jsonrpc: "2.0", method: "notifications/initialized" })}\n`);
  }

  async call(name: string, args: Record<string, unknown>): Promise<ToolResult> {
    const result = (await this.request("tools/call", { name, arguments: args })) as ToolResult;
    if (result.isError) throw new Error(`${name} 오류: ${texts(result).join("\n").slice(0, 500)}`);
    return result;
  }

  stop(): void {
    this.child.kill();
  }
}

function texts(result: ToolResult): string[] {
  return (result.content ?? []).filter((c) => c.type === "text" && c.text).map((c) => c.text as string);
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function repoRoot(): string {
  const result = spawnSync("git", ["rev-parse", "--show-toplevel"], { cwd: SCRIPT_DIR, encoding: "utf8" });
  if (result.status !== 0) throw new Error("저장소 root 를 찾지 못했다");
  return result.stdout.trim();
}

function parseArgs(argv: string[]): { positional: string[]; options: Map<string, string> } {
  const positional: string[] = [];
  const options = new Map<string, string>();
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg.startsWith("--")) {
      const value = argv[i + 1];
      if (value === undefined) throw new UsageError(`${arg} 에 값이 없다`);
      options.set(arg.slice(2), value);
      i++;
    } else positional.push(arg);
  }
  return { positional, options };
}

function numberArg(value: string | undefined, what: string): number {
  const n = Number(value);
  if (value === undefined || !Number.isFinite(n)) throw new UsageError(`${what} 이 숫자가 아니다: ${value ?? "(없음)"}`);
  return n;
}

function numbersArg(value: string | undefined, count: number, what: string): number[] {
  const parts = (value ?? "").split(",");
  if (parts.length !== count) throw new UsageError(`${what} 은 숫자 ${count}개를 쉼표로 잇는다: ${value ?? "(없음)"}`);
  return parts.map((part) => numberArg(part, what));
}

function stamp(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
}

/** 비교용으로 공백을 지운다. OCR 이 띄어쓰기를 다르게 읽어도 같은 줄로 보려는 것이다. */
function norm(line: string): string {
  return line.replace(/\s+/g, "");
}

/**
 * describe_screen 응답에서 --area 안의 글자 줄만 위에서 아래 순서로 꺼낸다.
 * 줄 끝의 (x, y) 좌표를 읽고, 좌표가 없는 줄(머리말 등)은 버린다.
 * 좌표를 하나도 못 읽으면 응답 형식이 바뀐 것이라 실패시킨다. 막대 글자가 섞이면 빠진 곳 찾기가 틀린다.
 */
export function screenLines(raw: string, top: number, bottom: number): string[] {
  const rows: { text: string; y: number }[] = [];
  let coordinateLines = 0;
  for (const line of raw.split("\n")) {
    const match = line.match(/^\s*(?:[-*•]|\d+[.)])?\s*(.*?)\s*(?:at|@|→)?\s*\(\s*-?\d+(?:\.\d+)?\s*,\s*(-?\d+(?:\.\d+)?)\s*\)\s*$/);
    if (!match) continue;
    coordinateLines++;
    const text = match[1].replace(/^"(.*)"$/, "$1").trim();
    const y = Number(match[2]);
    if (text && y >= top && y <= bottom) rows.push({ text, y });
  }
  if (coordinateLines === 0) throw new Error(`describe_screen 응답에서 좌표를 읽지 못했다. 응답 앞부분: ${raw.slice(0, 300)}`);
  return rows.sort((a, b) => a.y - b.y).map((row) => row.text);
}

/** 앞 화면에서 넘기는 쪽 가장자리의 줄(4자 이상인 첫 줄)이 새 화면에 있으면 겹친 것이다. */
export function overlaps(previous: string[], current: string[], towardTop: boolean): boolean {
  const ordered = towardTop ? previous : [...previous].reverse();
  const edge = ordered.map(norm).find((line) => line.length >= 4) ?? ordered.map(norm).find((line) => line.length > 0);
  if (!edge) return true;
  return current.some((line) => norm(line) === edge);
}

/** 이어 붙일 때 새 화면 맨 위에서 건너뛸 수 있는 줄 수. 가장자리에 잘린 말풍선을 OCR 이 다르게 읽은 경우다. */
const EDGE_SKIP = 2;

/**
 * 앞서 이은 글의 끝 구간과 새 화면의 앞 구간이 연속으로 같은 가장 긴 길이를 찾고, 새 화면에서 이어 붙일 첫 줄 번호를 돌려준다.
 * 한 줄만 찾으면 "확인했습니다" 같은 반복 응답이 뒤쪽 줄과 맞아 대화가 조용히 빠진다. 겹침이 없으면 -1 이다.
 */
export function overlapEnd(merged: string[], lines: string[]): number {
  const tail = merged.map(norm);
  const head = lines.map(norm);
  let best = { length: 0, end: -1 };
  for (let skip = 0; skip <= EDGE_SKIP && skip < head.length; skip++) {
    for (let length = Math.min(tail.length, head.length - skip); length > best.length; length--) {
      const same = Array.from({ length }, (_, k) => tail[tail.length - length + k] === head[skip + k]).every(Boolean);
      if (same) {
        best = { length, end: skip + length };
        break;
      }
    }
  }
  return best.end;
}

/**
 * 화면들을 읽는 순서(위쪽이 먼저)로 놓고, 앞 화면과 겹친 줄을 지워 잇는다.
 * screens 는 수집 순서이고 towardTop 이면 뒤집어 예전 내용이 먼저 오게 한다.
 */
export function mergeScreens(screens: string[][], gapsAfter: Set<number>, towardTop: boolean): string[] {
  const order = screens.map((lines, index) => ({ lines, index }));
  if (towardTop) order.reverse();
  const merged: string[] = [];
  for (let k = 0; k < order.length; k++) {
    const { lines, index } = order[k];
    if (k === 0) {
      merged.push(...lines);
      continue;
    }
    // 수집 순서로 index-1 과 index 사이(위로 넘기면 index 와 index+1 사이)가 빠졌는지 본다
    const gap = towardTop ? gapsAfter.has(index) : gapsAfter.has(index - 1);
    const keep = gap ? -1 : overlapEnd(merged, lines);
    if (keep >= 0) merged.push(...lines.slice(keep));
    else merged.push(GAP_MARK, ...lines);
  }
  return merged;
}

async function readScreen(mirroir: Mirroir, settle: number, top: number, bottom: number): Promise<string[]> {
  const result = await mirroir.call("describe_screen", { omit_screenshot: true, settle_ms: settle });
  return screenLines(texts(result).join("\n"), top, bottom);
}

async function collectText(mirroir: Mirroir, dir: string, max: number, swipe: number[], area: number[], duration: number, settle: number): Promise<number> {
  const [x, fromY, toY] = swipe;
  const [top, bottom] = area;
  const towardTop = toY > fromY;
  const half = (toY - fromY) / 2;
  const screens: string[][] = [];
  const gapsAfter = new Set<number>();
  let same = 0;
  mkdirSync(dir, { recursive: true });
  const save = (lines: string[]) => {
    writeFileSync(join(dir, `${String(screens.length).padStart(4, "0")}.txt`), `${lines.join("\n")}\n`);
    screens.push(lines);
  };

  save(await readScreen(mirroir, settle, top, bottom));
  while (screens.length < max) {
    await mirroir.call("swipe", { from_x: x, from_y: fromY, to_x: x, to_y: toY, duration_ms: duration });
    const previous = screens[screens.length - 1];
    let current = await readScreen(mirroir, settle, top, bottom);
    if (current.map(norm).join("\n") === previous.map(norm).join("\n")) {
      same++;
      if (same >= 2) break;
      continue;
    }
    same = 0;
    if (!overlaps(previous, current, towardTop)) {
      // 반 걸음 되돌려 빠진 자리를 다시 읽는다. 다음 쓸기는 여기서 이어진다
      await mirroir.call("swipe", { from_x: x, from_y: toY, to_x: x, to_y: toY - half, duration_ms: duration });
      current = await readScreen(mirroir, settle, top, bottom);
      if (!overlaps(previous, current, towardTop)) {
        gapsAfter.add(screens.length - 1);
        console.error(`빠졌을 수 있음: ${String(screens.length - 1).padStart(4, "0")}.txt 와 그다음 화면 사이`);
      }
    }
    save(current);
  }
  writeFileSync(join(dir, "all.txt"), `${mergeScreens(screens, gapsAfter, towardTop).join("\n")}\n`);
  console.log(`${dir}\n화면 ${screens.length}, 빠졌을 수 있는 곳 ${gapsAfter.size}, ${same >= 2 ? "끝에 닿아 멈춤" : "최대 화면 수에서 멈춤"}`);
  return 0;
}

async function record(mirroir: Mirroir, count: number, swipe: number[], duration: number, gap: number): Promise<number> {
  const [x, fromY, toY] = swipe;
  await mirroir.call("start_recording", {});
  try {
    for (let k = 0; k < count; k++) {
      await mirroir.call("swipe", { from_x: x, from_y: fromY, to_x: x, to_y: toY, duration_ms: duration });
      await sleep(gap);
    }
  } finally {
    console.log(texts(await mirroir.call("stop_recording", {})).join("\n"));
  }
  return 0;
}

function ocr(dir: string): number {
  const images = readdirSync(dir).filter((f) => /\.(jpe?g|png)$/i.test(f)).sort();
  if (images.length === 0) throw new UsageError(`이미지가 없다: ${dir}`);
  for (const image of images) {
    const result = spawnSync("npx", ["-y", "mirroir-mcp", "recognize-text", join(dir, image)], { cwd: "/tmp", encoding: "utf8", maxBuffer: 16 * 1024 * 1024 });
    if (result.status !== 0) throw new Error(`recognize-text 실패(${image}): ${result.stderr.trim().slice(0, 300)}`);
    // 출력은 줄마다 text 와 정규화 좌표(원점 왼쪽 아래)를 담은 JSON 배열이다. 위에서 아래 순서로 글자만 남긴다
    const rows = JSON.parse(result.stdout) as { text?: string; boundingBox?: { y?: number }; box?: number[] }[];
    const lines = rows
      .map((row) => ({ text: row.text ?? "", y: row.boundingBox?.y ?? row.box?.[1] ?? 0 }))
      .sort((a, b) => b.y - a.y)
      .map((row) => row.text);
    writeFileSync(join(dir, image.replace(/\.[^.]+$/, ".txt")), `${lines.join("\n")}\n`);
  }
  console.log(`${dir}\n글자로 읽은 이미지 ${images.length}`);
  return 0;
}

async function main(argv: string[]): Promise<number> {
  const { positional, options } = parseArgs(argv);
  const [command, ...rest] = positional;
  const app = options.get("app") ?? "pickle";
  if (!NAME.test(app)) throw new UsageError(`--app 은 영문 소문자, 숫자, 하이픈으로 쓴다: ${app}`);

  if (command === "ocr") return ocr(rest[0] ?? "");
  if (command !== "call" && command !== "text" && command !== "record") throw new UsageError(`모르는 명령이다: ${command ?? "(없음)"}`);
  if (command === "call" && (rest.length === 0 || rest.length % 2 !== 0)) throw new UsageError("call 은 <도구> <JSON 인자> 짝으로 준다");
  const calls = command === "call" ? Array.from({ length: rest.length / 2 }, (_, k) => ({ name: rest[2 * k], args: JSON.parse(rest[2 * k + 1]) as Record<string, unknown> })) : [];
  const swipe = command === "call" ? [] : numbersArg(options.get("swipe"), 3, "--swipe");
  const area = command === "text" ? numbersArg(options.get("area"), 2, "--area") : [];
  const count = command === "call" ? 0 : numberArg(rest[0], command === "text" ? "최대 화면 수" : "쓸기 횟수");
  const duration = numberArg(options.get("duration") ?? "280", "--duration");

  const mirroir = new Mirroir();
  try {
    await mirroir.start();
    if (command === "call") {
      for (const { name, args } of calls) {
        const result = await mirroir.call(name, args);
        for (const c of result.content ?? []) console.log(c.type === "text" ? c.text : `[${c.type}]`);
      }
      return 0;
    }
    if (command === "text") {
      const dir = join(repoRoot(), ".orch/previews", app, `text-${stamp()}`);
      return await collectText(mirroir, dir, count, swipe, area, duration, numberArg(options.get("settle") ?? "250", "--settle"));
    }
    return await record(mirroir, count, swipe, duration, numberArg(options.get("gap") ?? "400", "--gap"));
  } finally {
    mirroir.stop();
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  main(process.argv.slice(2)).then(
    (code) => {
      process.exitCode = code;
    },
    (error: unknown) => {
      if (error instanceof UsageError) {
        // 사용법의 원본은 이 파일의 머리 주석이다
        const header = readFileSync(fileURLToPath(import.meta.url), "utf8").split("\n").slice(1).filter((line, i, all) => all.slice(0, i + 1).every((l) => l.startsWith("//")));
        console.error(`${error.message}\n\n${header.map((line) => line.replace(/^\/\/ ?/, "")).join("\n")}`);
        process.exitCode = 2;
      } else {
        console.error(error instanceof Error ? error.message : error);
        process.exitCode = 1;
      }
    },
  );
}
