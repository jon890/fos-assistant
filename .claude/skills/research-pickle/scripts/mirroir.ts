#!/usr/bin/env node
// mirroir-mcp 를 stdio MCP 로 띄워 iPhone 미러링 화면의 글자를 읽고 녹화한다. research-pickle 스킬의 1단계가 긴 화면을 글자로 모을 때 쓴다.
//
// 사용법: node .claude/skills/research-pickle/scripts/mirroir.ts <명령> [인자] [--app <이름>]
//   call <도구> <JSON 인자> [<도구> <JSON 인자> ...]
//       mirroir-mcp 도구를 한 프로세스 안에서 차례로 부르고 글자 응답을 보인다. 이미지는 [image] 로만 표시한다
//   text <최대 화면 수> (--swipe <x>,<시작 y>,<끝 y> | --scroll <x>,<y>,<dy>) --area <위 y>,<아래 y>
//        [--duration <ms>] [--settle <ms>] [--pause <ms>] [--dismiss <keycode>,<ms>] [--cover <글자>] [--same <횟수>]
//       화면 글자를 OCR 로 읽고 넘기기를 되풀이한다. 화면마다 글자만 .orch/previews/<앱>/text-<시각>/NNNN.txt 에 두고,
//       겹친 줄을 지워 이은 글을 all.txt 에 둔다. --area 밖의 글자(위 머리 막대, 아래 입력 막대)는 빼고 비교한다
//       --swipe 는 mirroir-mcp 의 swipe 로, --scroll 은 mirror.ts trackpad 로 넘긴다(dy 가 양수면 위쪽 내용)
//       --dismiss 를 주면 화면을 읽은 뒤 ms 가 지나야 다음 입력을 보내고, 보내기 전에 그 키를 누른다.
//         화면을 찍으면 앱이 덮는 창(예: 캡처 공유 창)을 띄울 때 쓴다. 키는 mirror.ts key 로 보낸다
//       --cover 를 주면 읽은 화면에 그 글자가 있을 때 덮는 창이 떠 있는 것으로 보고 --dismiss 의 키를 누른 뒤 다시 읽는다
//       --pause 는 넘긴 뒤 읽기 전에 쉬는 시간이다. --settle 0 으로 첫 프레임을 읽을 때 넘기기 전 화면을 읽지 않게 한다
//       같은 화면이 --same 번(기본 2) 더 이어지면 끝에 닿은 것으로 보고 멈춘다(기본 duration 280, settle 250, pause 600)
//   record <넘기기 횟수> (--swipe <x>,<시작 y>,<끝 y> | --scroll <x>,<y>,<dy>) [--duration <ms>] [--gap <ms>]
//   record --wait <초>
//       화면 녹화를 켠 채 멈추지 않고 넘기고, 녹화를 끈 뒤 .mov 경로를 보인다(기본 gap 400)
//       --wait 를 주면 아무 입력 없이 그 시간만 녹화한다. 사용자가 직접 넘기는 동안 녹화할 때 쓴다
//   record --run '<동작>; <동작> ...' [--timeout <초>] [--fps <값>]
//       녹화를 켠 채 동작을 차례로 돌리고, 녹화를 끈 뒤 mirror.ts frames 로 프레임 폴더를 만들고 녹화 파일을 지운다(기본 timeout 120, fps 2)
//       동작은 ; 나 줄바꿈으로 나누고, mirror.ts 의 tap, wheel, trackpad, swipe, flick, key 명령과 wait <ms>(그만큼 쉬기)만 받는다
//         예: --run 'tap 140 838; wait 1500; key 53; wait 800'
//       동작이 실패하거나 timeout 안에 끝나지 않으면 그 동작의 하위 프로세스까지 끄고 남은 동작을 멈춘다. 녹화를 끈 뒤 녹화 파일을 지우지 않고 경로를 보이고 1 로 끝난다
//       frames 가 실패해도 녹화 파일은 남긴다. --run 은 넘기기 횟수, --swipe, --scroll, --wait 와 함께 주지 않는다
//   record <최대 넘기기 수> --orca-scroll <x>,<y>,<pages> [--direction up|down] [--chunk <넘기기 수>] [--gap <ms>] [--fps <값>]
//          [--area <위 y>,<아래 y> --height <창 높이>]
//       녹화를 켠 채 orca computer scroll --no-screenshot 으로 넘기고, 넘기기마다 멈춘 화면 한 장만 .orch/previews/<앱>/scroll-<시각>/ 에 남긴 뒤
//       ocr 로 all.txt 를 만든다. 녹화는 --chunk 번(기본 10) 넘길 때마다 끊고, 한 묶음에서 새 화면이 없으면 끝에 닿은 것으로 보고 멈춘다
//       --gap 은 넘긴 뒤 화면이 멈출 때까지 쉬는 시간(기본 500), --fps 는 녹화에서 뽑는 프레임 수(기본 4)다
//       --direction up(기본)은 위쪽(예전) 내용으로 넘긴다. --area 와 --height 는 ocr 과 같다
//   ocr <이미지 폴더> [--area <위 y>,<아래 y> --height <창 높이>] [--direction up|down]
//       폴더의 jpg, png 마다 mirroir-mcp recognize-text 로 글자를 읽어 같은 이름의 .txt 로 두고, 파일 이름 순서대로
//       겹친 줄을 지워 이은 글을 all.txt 에 둔다. 겹침이 없는 곳에는 빠졌을 수 있다는 표시를 넣는다. 상대 경로도 받는다
//       --area 는 text 와 같은 point 범위이고, --height 는 그 point 를 이미지 비율로 바꿀 창 높이(mirror.ts window 의 height)다
//       --direction 은 프레임을 찍는 동안 넘긴 쪽이다. up(기본)은 위쪽(예전) 내용으로 넘긴 것이라 마지막 프레임이 all.txt 맨 앞에 온다
//
// 쓸기 방향: 시작 y 보다 끝 y 가 크면 손가락이 아래로 움직여 위쪽(예전) 내용이 나온다.
// 빠진 곳 찾기: 앞 화면에서 넘기는 쪽 가장자리 줄(위로 넘기면 맨 위 줄)이 새 화면에 없으면 빠진 곳이다. 줄은 공백과 기호를 지우고 비교한다(norm).
//   그 자리는 반 걸음 되돌려 다시 읽고, 그래도 겹치지 않으면 all.txt 에 "--- 빠졌을 수 있음 ---" 을 넣는다.
// 실측(2026-12-06, Pickle 기본 채팅): CGEvent 휠과 빠른 쓸기는 움직이지 않았고 이 도구의 swipe(260~300ms)는 넘어갔다.
//   화면 한 장을 넘기면 중간이 빠졌고 반 장(y 235 에서 560)이 맞았다. 대기는 250ms, 글자 읽기는 화면당 약 2초였다.
// 실측(2026-12-07, Pickle 기본 채팅): 이 도구의 swipe 는 공유 창이 없을 때도 움직이지 않았고, mirror.ts trackpad 가 넘겼다.
//   describe_screen(스크린샷 유무와 상관없이)과 swipe 는 미러링 창을 정지 화면으로 찍으므로 Pickle 이 1초 안팎에 공유 창을 띄운다.
//   녹화는 띄우지 않았다. 그래서 text 는 --settle 0 과 --dismiss, --cover 로 돌리고, 화면 하나에 약 12초 걸렸다.
// mirroir-mcp 는 npx -y mirroir-mcp 로 받아 이 프로세스의 자식으로만 띄운다. Claude 설정에 MCP 서버로 등록하지 않는다.
// 입력 때 미러링 창이 앞으로 나온다. 사용자가 맥을 쓰지 않을 때 돌린다.
//
// 종료 코드: 0 성공, 1 실행 실패(mirroir-mcp, 도구 오류), 2 사용법 오류.
import { spawn, spawnSync, type ChildProcessWithoutNullStreams } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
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

/**
 * 겹침 비교용 값. NFKC 로 바꾸고 공백과 기호(문장 부호, 물결표, 가운뎃점 등)를 지운다. 이어 붙인 결과에는 원래 줄을 쓴다.
 * OCR 이 같은 줄을 공백과 기호만 다르게 읽는다(예: "16:50 ~" 과 "16:50~"). 2026-12-12 녹화 224장에서 줄을 그대로 비교하면
 * 223쌍 중 213곳이 겹치지 않았고, 이 값으로 비교하면 222쌍이 겹쳤다.
 * 한 글자 다른 줄까지 같게 보지는 않는다. 남은 차이가 1쌍뿐이었고, 받아 주면 "16:50" 과 "16:51" 같은 다른 줄을 같은 줄로 보아
 * 대화가 표시 없이 빠진다. 빠졌을 수 있다는 표시가 하나 더 남는 쪽이 낫다.
 */
export function norm(line: string): string {
  // 한글 아래아(ㆍ)는 글자로 분류되지만 OCR 이 가운뎃점을 그렇게 읽으므로 함께 지운다. NFKC 는 U+318D 를 U+119E 로 바꾼다
  return line.normalize("NFKC").replace(/[\s\p{P}\p{S}\u119E]+/gu, "");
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

/** describe_screen 응답에 글자가 정확히 cover 인 요소가 있으면 덮는 창이 떠 있는 것이다. 대화 안의 같은 낱말에는 걸리지 않게 요소 전체를 비교한다. */
export function covered(raw: string, cover: string): boolean {
  return raw.split("\n").some((line) => line.match(/^\s*(?:[-*•]|\d+[.)])?\s*"(.*)"\s*(?:at|@|→)/)?.[1].trim() === cover);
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
 * 겹친 구간에서 맞지 않아도 받아 주는 줄 수(두 구간을 합쳐 센다). 맞은 줄이 세 줄 미만이면 가장자리에 잘린 줄 몫만 받는다.
 * 2026-12-12 녹화 600장에서 OCR 이 같은 높이의 이웃한 두 줄을 화면마다 다른 순서로 읽거나 한 화면에서만 다르게 읽어,
 * 맞은 줄 세 줄마다 한 줄만 받으면 이웃 화면 599쌍 중 52쌍, 맞은 줄 수만큼 받으면 1쌍에 빠짐 표시가 붙었다.
 * 그때 이어 붙인 줄 수는 아래 화면에서 위 화면에 없는 뒤쪽 줄 수보다 적은 적이 없었다(대화를 지운 쌍이 없었다).
 */
function allowedUnmatched(lcs: number): number {
  return lcs >= 3 ? 2 * EDGE_SKIP + lcs : EDGE_SKIP;
}

/**
 * 앞서 이은 글의 끝 구간과 새 화면의 앞 구간이 겹치는 자리를 찾고, 새 화면에서 이어 붙일 첫 줄 번호를 돌려준다. 겹침이 없으면 -1 이다.
 * 두 구간의 가장 긴 공통 부분 수열(LCS)로 맞춘다. OCR 이 한 화면에서만 한 줄을 다르게 읽거나 더 읽어도 겹침을 찾게 하려는 것이다.
 * 맞지 않은 줄은 allowedUnmatched 까지 받는다. 그 줄은 앞서 이은 쪽을 남긴다.
 * 맞은 줄 수가 같으면 새 화면을 덜 쓰는 자리를 고른다. "확인했습니다" 같은 반복 응답이 뒤쪽 줄과 맞아 그 사이 대화가 빠지지 않게 하려는 것이다.
 */
export function overlapEnd(merged: string[], lines: string[]): number {
  const head = lines.map(norm);
  const tail = merged.slice(-(head.length + 2 * EDGE_SKIP)).map(norm);
  // 기호만 있는 줄은 비교값이 빈 글자라 서로 같아진다. 빈 줄끼리는 맞은 것으로 세지 않는다
  const same = (a: string, b: string) => a.length > 0 && a === b;
  let best = { lcs: 0, end: -1, t: 0 };
  for (let t = 1; t <= tail.length; t++) {
    const window = tail.slice(tail.length - t);
    // row[e] 는 window 와 head 앞 e 줄의 LCS 길이다
    let row = new Array<number>(head.length + 1).fill(0);
    for (const a of window) {
      const next = new Array<number>(head.length + 1).fill(0);
      for (let e = 1; e <= head.length; e++) next[e] = same(a, head[e - 1]) ? row[e - 1] + 1 : Math.max(row[e], next[e - 1]);
      row = next;
    }
    for (let e = 1; e <= head.length; e++) {
      const lcs = row[e];
      if (lcs === 0 || t - lcs + (e - lcs) > allowedUnmatched(lcs)) continue;
      // 맞은 줄이 세 줄 미만이면 앞서 이은 글의 끝 줄부터 모두 맞아야 한다. 앞쪽의 반복 인사나 응답과 맞아 실제 겹침을 건너뛰고 새 대화를 지우지 않게 하려는 것이다
      if (lcs < 3 && t !== lcs) continue;
      if (lcs > best.lcs || (lcs === best.lcs && (e < best.end || (e === best.end && t < best.t)))) best = { lcs, end: e, t };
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

/** mirror.ts 의 명령을 부른다. 화면을 찍지 않는 입력(trackpad, key)이라 덮는 창을 띄우지 않는다. */
function mirrorInput(args: string[]): void {
  const result = spawnSync("node", [join(SCRIPT_DIR, "mirror.ts"), ...args], { encoding: "utf8" });
  if (result.status !== 0) throw new Error(`mirror.ts ${args.join(" ")} 실패: ${result.stderr.trim().slice(0, 300)}`);
}

/**
 * `ps -A -o pid=,pgid=,stat=` 출력에서 그 프로세스 그룹에 아직 도는 프로세스의 pid 를 꺼낸다.
 * 끝났지만 회수되지 않은 좀비(상태 Z)는 입력을 보낼 수 없으므로 뺀다. 고아를 회수하지 않는 컨테이너에서는 좀비가 오래 남는다.
 */
export function liveGroupMembers(psOutput: string, pgid: number): number[] {
  return psOutput
    .split("\n")
    .map((line) => line.trim().split(/\s+/))
    .filter(([pid, group, stat]) => pid && Number(group) === pgid && stat && !stat.startsWith("Z"))
    .map(([pid]) => Number(pid));
}

/** 프로세스 그룹 전체를 끈다. 이미 모두 끝났으면 아무 일도 하지 않는다. */
function killGroup(pgid: number): void {
  try {
    process.kill(-pgid, "SIGKILL");
  } catch {
    // 그룹이 이미 없다
  }
}

/** 프로세스 그룹에 아직 도는 프로세스가 있는지 본다. */
function groupAlive(pgid: number): boolean {
  const result = spawnSync("ps", ["-A", "-o", "pid=,pgid=,stat="], { encoding: "utf8" });
  if (result.status !== 0) throw new Error(`ps 로 프로세스를 보지 못했다: ${result.stderr.trim().slice(0, 300)}`);
  return liveGroupMembers(result.stdout, pgid).length > 0;
}

/**
 * 명령을 자기 프로세스 그룹으로 띄우고, timeoutMs 가 지나면 그룹 전체를 끈 뒤 모두 끝난 것을 확인하고 실패시킨다.
 * mirror.ts 는 실제 입력을 보내는 mirror.swift 바이너리를 다시 자식으로 띄운다. Node 프로세스만 끄면 그 바이너리가 남아
 * 녹화를 끈 뒤에도 미러링 화면을 계속 조작한다.
 */
export function runWithin(command: string, args: string[], timeoutMs: number, label: string): Promise<void> {
  return new Promise((resolve, reject) => {
    const child = spawn(command, args, { detached: true, stdio: ["ignore", "ignore", "pipe"] });
    let stderr = "";
    let timedOut = false;
    child.stderr.on("data", (chunk) => {
      stderr += chunk;
    });
    const timer = setTimeout(() => {
      timedOut = true;
      if (child.pid !== undefined) killGroup(child.pid);
    }, timeoutMs);
    child.on("error", (error) => {
      clearTimeout(timer);
      reject(new Error(`${label} 를 띄우지 못했다: ${error.message}`));
    });
    child.on("close", async (code) => {
      clearTimeout(timer);
      if (!timedOut) {
        if (code === 0) resolve();
        else reject(new Error(`${label} 실패: ${stderr.trim().slice(0, 300)}`));
        return;
      }
      // 자식이 끝난 뒤에도 같은 그룹의 손자가 남았으면 다시 끄고, 모두 끝날 때까지 기다린다
      const pid = child.pid as number;
      for (let k = 0; k < 50 && groupAlive(pid); k++) {
        killGroup(pid);
        await sleep(100);
      }
      if (groupAlive(pid)) reject(new Error(`${label} 가 제한 시간 안에 끝나지 않았고, 끈 뒤에도 하위 프로세스가 남았다(프로세스 그룹 ${pid})`));
      else reject(new Error(`${label} 가 제한 시간 안에 끝나지 않아 껐다`));
    });
  });
}

/** record --run 이 받는 mirror.ts 명령이다. 화면을 찍는 see, loop 와 녹화와 겹치는 frames 는 받지 않는다. */
const RUN_COMMANDS = new Set(["tap", "wheel", "trackpad", "swipe", "flick", "key"]);

export type RunStep = { kind: "mirror"; args: string[] } | { kind: "wait"; ms: number };

/**
 * record --run 의 글을 동작 목록으로 바꾼다. 동작은 ; 나 줄바꿈으로 나누고 빈 동작은 건너뛴다.
 * 녹화를 켠 뒤에 틀린 동작을 만나면 녹화가 버려지므로, 미러링을 건드리기 전에 명령 이름과 인자 모양을 모두 본다.
 */
export function parseRunSteps(text: string): RunStep[] {
  const steps = text
    .split(/[;\n]/)
    .map((part) => part.trim().split(/\s+/).filter(Boolean))
    .filter((words) => words.length > 0)
    .map(([command, ...args]): RunStep => {
      if (command === "wait") {
        if (args.length !== 1) throw new UsageError(`wait 는 쉴 시간(ms) 하나를 받는다: wait ${args.join(" ")}`);
        const ms = numberArg(args[0], "wait 의 ms");
        if (ms < 0) throw new UsageError(`wait 의 ms 는 0 이상이다: ${ms}`);
        return { kind: "wait", ms };
      }
      if (!RUN_COMMANDS.has(command)) throw new UsageError(`--run 은 ${[...RUN_COMMANDS].join(", ")}, wait 만 받는다: ${command}`);
      if (args.length === 0) throw new UsageError(`${command} 에 인자가 없다`);
      for (const [k, arg] of args.entries()) {
        const cmdKey = command === "key" && k === 1 && arg === "cmd";
        if (!cmdKey && !Number.isFinite(Number(arg))) throw new UsageError(`${command} 의 인자는 숫자다: ${arg}`);
      }
      return { kind: "mirror", args: [command, ...args] };
    });
  if (steps.length === 0) throw new UsageError("--run 에 동작이 없다");
  return steps;
}

/** stop_recording 응답("Recording saved to: <경로>")에서 녹화 파일 경로를 꺼낸다. 없으면 undefined 다. */
export function recordingFile(text: string): string | undefined {
  return text.match(/(\/[^\n]*?\.mov)\b/)?.[1];
}

type TextOptions = {
  swipe?: number[];
  scroll?: number[];
  area: number[];
  duration: number;
  settle: number;
  dismiss?: number[];
  cover?: string;
  pause: number;
  sameLimit: number;
};

async function collectText(mirroir: Mirroir, dir: string, max: number, o: TextOptions): Promise<number> {
  const [top, bottom] = o.area;
  // 넘기기 한 번과 그 반만큼 되돌리기. towardTop 이면 위쪽(예전) 내용이 나온다
  let move: (fraction: number) => Promise<void>;
  let towardTop: boolean;
  if (o.scroll) {
    const [x, y, dy] = o.scroll;
    towardTop = dy > 0;
    move = async (fraction) => mirrorInput(["trackpad", String(x), String(y), String(Math.round(dy * fraction))]);
  } else {
    const [x, fromY, toY] = o.swipe as number[];
    towardTop = toY > fromY;
    move = async (fraction) => {
      const endY = fromY + (toY - fromY) * Math.abs(fraction);
      if (fraction > 0) await mirroir.call("swipe", { from_x: x, from_y: fromY, to_x: x, to_y: endY, duration_ms: o.duration });
      else await mirroir.call("swipe", { from_x: x, from_y: toY, to_x: x, to_y: toY - (endY - fromY), duration_ms: o.duration });
    };
  }
  let lastRead = 0;
  // 입력 전에 덮는 창이 뜰 시간을 기다렸다가 닫는다. 창이 없을 때 누르는 키는 아무 일도 하지 않아야 한다
  const beforeInput = async () => {
    if (!o.dismiss) return;
    const [key, wait] = o.dismiss;
    await sleep(Math.max(0, lastRead + wait - Date.now()));
    mirrorInput(["key", String(key)]);
    await sleep(400);
  };
  // 덮는 창은 읽는 도중에 올라오기도 한다. 그때는 직전 읽기가 띄울 창까지 기다렸다 닫고 다시 읽는다
  const read = async (): Promise<string[]> => {
    for (let attempt = 0; attempt < 5; attempt++) {
      const result = await mirroir.call("describe_screen", { omit_screenshot: true, settle_ms: o.settle });
      lastRead = Date.now();
      const raw = texts(result).join("\n");
      if (!o.cover || !covered(raw, o.cover)) return screenLines(raw, top, bottom);
      if (!o.dismiss) throw new Error(`덮는 창(${o.cover})이 떠 있다. --dismiss 로 닫을 키를 준다`);
      await beforeInput();
    }
    throw new Error(`덮는 창(${o.cover})이 닫히지 않는다. 멈추고 화면을 확인한다`);
  };
  const screens: string[][] = [];
  const gapsAfter = new Set<number>();
  let same = 0;
  mkdirSync(dir, { recursive: true });
  const save = (lines: string[]) => {
    writeFileSync(join(dir, `${String(screens.length).padStart(4, "0")}.txt`), `${lines.join("\n")}\n`);
    screens.push(lines);
  };

  save(await read());
  while (screens.length < max) {
    await beforeInput();
    await move(1);
    await sleep(o.pause);
    const previous = screens[screens.length - 1];
    let current = await read();
    if (current.map(norm).join("\n") === previous.map(norm).join("\n")) {
      same++;
      if (same >= o.sameLimit) break;
      continue;
    }
    same = 0;
    if (!overlaps(previous, current, towardTop)) {
      // 반 걸음 되돌려 빠진 자리를 다시 읽는다. 다음 넘기기는 여기서 이어진다
      await beforeInput();
      await move(-0.5);
      await sleep(o.pause);
      current = await read();
      if (!overlaps(previous, current, towardTop)) {
        gapsAfter.add(screens.length - 1);
        console.error(`빠졌을 수 있음: ${String(screens.length - 1).padStart(4, "0")}.txt 와 그다음 화면 사이`);
      }
    }
    save(current);
  }
  writeFileSync(join(dir, "all.txt"), `${mergeScreens(screens, gapsAfter, towardTop).join("\n")}\n`);
  console.log(`${dir}\n화면 ${screens.length}, 빠졌을 수 있는 곳 ${gapsAfter.size}, ${same >= o.sameLimit ? "끝에 닿아 멈춤" : "최대 화면 수에서 멈춤"}`);
  return 0;
}

async function record(mirroir: Mirroir, count: number, swipe: number[] | undefined, scroll: number[] | undefined, duration: number, gap: number, waitSeconds: number): Promise<number> {
  await mirroir.call("start_recording", {});
  try {
    if (waitSeconds > 0) console.error(`녹화 중이다. ${waitSeconds}초 뒤 끈다`);
    await sleep(waitSeconds * 1000);
    for (let k = 0; k < count; k++) {
      if (scroll) mirrorInput(["trackpad", ...scroll.map(String)]);
      else if (swipe) {
        const [x, fromY, toY] = swipe;
        await mirroir.call("swipe", { from_x: x, from_y: fromY, to_x: x, to_y: toY, duration_ms: duration });
      }
      await sleep(gap);
    }
  } finally {
    console.log(texts(await mirroir.call("stop_recording", {})).join("\n"));
  }
  return 0;
}

/**
 * 녹화를 켠 채 동작을 차례로 돌린다. 시간 제한은 동작 전체에 걸고, 넘으면 남은 동작을 멈춘다.
 * 동작이 성공하면 frames 로 프레임 폴더를 만들고 녹화 파일을 지운다. 실패하면 녹화 파일을 남겨 다시 뽑을 수 있게 한다.
 */
async function recordRun(mirroir: Mirroir, steps: RunStep[], timeoutSeconds: number, fps: number): Promise<number> {
  await mirroir.call("start_recording", {});
  let failure: Error | undefined;
  let stopText = "";
  try {
    const deadline = Date.now() + timeoutSeconds * 1000;
    for (const step of steps) {
      const left = deadline - Date.now();
      const label = step.kind === "wait" ? `wait ${step.ms}` : step.args.join(" ");
      if (left <= 0 || (step.kind === "wait" && step.ms > left)) throw new Error(`${timeoutSeconds}초 제한 안에 동작이 끝나지 않아 ${label} 부터 멈췄다`);
      if (step.kind === "wait") await sleep(step.ms);
      else await runWithin("node", [join(SCRIPT_DIR, "mirror.ts"), ...step.args], left, `mirror.ts ${label}`);
    }
  } catch (error) {
    failure = error instanceof Error ? error : new Error(String(error));
  } finally {
    stopText = texts(await mirroir.call("stop_recording", {})).join("\n");
  }
  const mov = recordingFile(stopText);
  if (failure) {
    console.error(`${failure.message}\n녹화 파일을 남긴다: ${mov ?? stopText}`);
    return 1;
  }
  if (!mov || !existsSync(mov)) {
    console.error(`녹화 파일을 찾지 못했다. stop_recording 응답: ${stopText.slice(0, 300)}`);
    return 1;
  }
  const frames = spawnSync("node", [join(SCRIPT_DIR, "mirror.ts"), "frames", mov, "--fps", String(fps)], { stdio: "inherit" });
  if (frames.status !== 0) {
    console.error(`frames 가 실패했다. 녹화 파일을 남긴다: ${mov}`);
    return 1;
  }
  rmSync(mov);
  return 0;
}

/**
 * 이웃 프레임의 차이(diffs[i] 는 프레임 i 와 i+1 의 차이)로 멈춘 화면을 고른다.
 * 차이가 still 미만으로 이어진 구간을 멈춘 화면으로 보고 구간의 마지막 프레임 번호를 돌려준다. 움직이다 멈추는 끝자락보다 늦은 프레임이 덜 흐리다.
 * 넘기는 중의 프레임은 글자가 흐리거나 되튐으로 같은 내용이 되풀이돼, 이어 붙일 때 겹침을 못 찾아 빠짐 표시가 붙는다(2026-12-12 실측).
 */
export function stillFrames(diffs: number[], still = 1): number[] {
  const picked: number[] = [];
  for (let i = 0; i < diffs.length; i++) {
    if (diffs[i] < still && !(diffs[i + 1] < still)) picked.push(i + 1);
  }
  return picked;
}

/** mirror.ts diffs 로 이웃한 이미지마다 픽셀 평균 차이를 얻는다. */
function imageDiffs(files: string[]): number[] {
  if (files.length < 2) return [];
  const result = spawnSync("node", [join(SCRIPT_DIR, "mirror.ts"), "diffs", ...files], { encoding: "utf8" });
  if (result.status !== 0) throw new Error(`mirror.ts diffs 실패: ${result.stderr.trim().slice(0, 300)}`);
  return result.stdout.trim().split("\n").map(Number);
}

const MIRROR_BUNDLE = "com.apple.ScreenContinuity";

/**
 * orca computer scroll 로 미러링 창을 넘긴다. 미러링 창을 앞으로 가져오지 않고 보낸다.
 * --no-screenshot 을 빼면 정지 화면을 찍어 Pickle 이 공유 창을 띄우므로 늘 붙인다.
 */
function orcaScroll(x: number, y: number, pages: number, direction: "up" | "down"): void {
  const args = ["computer", "scroll", "--app", MIRROR_BUNDLE, "--x", String(x), "--y", String(y), "--direction", direction, "--pages", String(pages), "--no-screenshot", "--json"];
  const result = spawnSync("orca", args, { encoding: "utf8", timeout: 15000 });
  let ok = false;
  try {
    ok = result.status === 0 && (JSON.parse(result.stdout) as { ok?: boolean }).ok === true;
  } catch {
    ok = false;
  }
  if (!ok) throw new Error(`orca computer scroll 실패: ${(result.stderr || result.stdout || result.error?.message || "").trim().slice(0, 300)}`);
}

type OrcaScrollOptions = {
  x: number;
  y: number;
  pages: number;
  direction: "up" | "down";
  max: number;
  chunk: number;
  gap: number;
  fps: number;
  area?: { top: number; bottom: number; height: number };
};

/**
 * 녹화를 켠 채 orca computer scroll 로 넘기고, 넘기기마다 멈춘 화면 한 장만 남겨 글자를 읽고 이어 붙인다.
 * 녹화는 chunk 번 넘길 때마다 끊는다. 한 묶음에서 새 화면이 하나도 나오지 않으면 끝에 닿은 것으로 보고 멈춘다.
 * 녹화를 끊어야 끝에 닿았는지 볼 수 있다. 정지 화면을 찍어 보면 Pickle 이 공유 창을 띄운다.
 */
async function recordOrcaScroll(mirroir: Mirroir, dir: string, o: OrcaScrollOptions): Promise<number> {
  // 미러링 창이 없으면 녹화를 켜기 전에 멈춘다. mirror.swift 도 여기서 컴파일된다
  mirrorInput(["window"]);
  mkdirSync(dir, { recursive: true });
  const started = Date.now();
  const kept: string[] = [];
  let scrolls = 0;
  let ended = false;
  for (let round = 0; scrolls < o.max; round++) {
    const work = join(dir, `round-${round}`);
    mkdirSync(work);
    await mirroir.call("start_recording", {});
    let failure: Error | undefined;
    let stopText = "";
    try {
      // 녹화 첫 부분에 멈춘 화면이 있어야 첫 화면(또는 앞 묶음의 마지막 화면)을 고를 수 있다
      await sleep(o.gap);
      for (let k = 0; k < o.chunk && scrolls < o.max; k++) {
        orcaScroll(o.x, o.y, o.pages, o.direction);
        scrolls++;
        await sleep(o.gap);
      }
    } catch (error) {
      failure = error instanceof Error ? error : new Error(String(error));
    } finally {
      stopText = texts(await mirroir.call("stop_recording", {})).join("\n");
    }
    const mov = recordingFile(stopText);
    if (failure) {
      console.error(`${failure.message}\n녹화 파일을 남긴다: ${mov ?? stopText}`);
      return 1;
    }
    if (!mov || !existsSync(mov)) {
      console.error(`녹화 파일을 찾지 못했다. stop_recording 응답: ${stopText.slice(0, 300)}`);
      return 1;
    }
    const ffmpeg = spawnSync("ffmpeg", ["-loglevel", "error", "-i", mov, "-vf", `fps=${o.fps}`, "-q:v", "3", join(work, "%04d.jpg")], { stdio: "inherit" });
    if (ffmpeg.status !== 0) {
      console.error(`ffmpeg 가 실패했다. 녹화 파일을 남긴다: ${mov}`);
      return 1;
    }
    rmSync(mov);
    const frames = readdirSync(work).filter((f) => f.endsWith(".jpg")).sort().map((f) => join(work, f));
    let added = 0;
    for (const index of stillFrames(imageDiffs(frames))) {
      const last = kept.at(-1);
      if (last && imageDiffs([last, frames[index]])[0] < 1) continue;
      const dest = join(dir, `${String(kept.length).padStart(4, "0")}.jpg`);
      renameSync(frames[index], dest);
      kept.push(dest);
      added++;
    }
    rmSync(work, { recursive: true });
    console.error(`넘기기 ${scrolls}, 멈춘 화면 ${kept.length}(이번 묶음 ${added})`);
    if (added === 0) {
      ended = true;
      break;
    }
  }
  if (kept.length === 0) {
    console.error("멈춘 화면을 하나도 얻지 못했다. --gap 을 늘리거나 --fps 를 높인다");
    return 1;
  }
  const code = ocr(dir, o.area, o.direction === "up");
  console.log(`넘기기 ${scrolls}, 멈춘 화면 ${kept.length}, ${Math.round((Date.now() - started) / 1000)}초, ${ended ? "끝에 닿아 멈춤" : "최대 넘기기 수에서 멈춤"}`);
  return code;
}

/**
 * recognize-text 출력(줄마다 text 와 정규화 좌표 [[x, y], [w, h]], 원점 왼쪽 아래)에서 글자를 위에서 아래 순서로 꺼낸다.
 * area 를 주면 상자 가운데의 point 높이가 그 범위 안인 줄만 남긴다.
 */
export function ocrLines(rows: { text?: string; boundingBox?: number[][] }[], area?: { top: number; bottom: number; height: number }): string[] {
  return rows
    .map((row) => {
      const [[, y], [, h]] = row.boundingBox ?? [[0, 0], [0, 0]];
      return { text: (row.text ?? "").trim(), fromTop: 1 - y - h / 2 };
    })
    .filter((row) => row.text && (!area || (row.fromTop * area.height >= area.top && row.fromTop * area.height <= area.bottom)))
    .sort((a, b) => a.fromTop - b.fromTop)
    .map((row) => row.text);
}

function ocr(dir: string, area: { top: number; bottom: number; height: number } | undefined, towardTop: boolean): number {
  const images = readdirSync(dir).filter((f) => /\.(jpe?g|png)$/i.test(f)).sort();
  if (images.length === 0) throw new UsageError(`이미지가 없다: ${dir}`);
  const screens: string[][] = [];
  for (const image of images) {
    // recognize-text 는 /tmp 에서 돌리므로 상대 경로를 주면 이미지를 못 찾는다(2026-12-12 실측). 절대 경로로 바꿔 준다
    const result = spawnSync("npx", ["-y", "mirroir-mcp", "recognize-text", resolve(dir, image)], { cwd: "/tmp", encoding: "utf8", maxBuffer: 16 * 1024 * 1024 });
    if (result.status !== 0) throw new Error(`recognize-text 실패(${image}): ${result.stderr.trim().slice(0, 300)}`);
    const lines = ocrLines(JSON.parse(result.stdout), area);
    writeFileSync(join(dir, image.replace(/\.[^.]+$/, ".txt")), `${lines.join("\n")}\n`);
    // 글자가 같은 프레임은 이을 때 건너뛴다. 넘기는 사이의 멈춘 프레임이다
    if (lines.length > 0 && lines.map(norm).join("\n") !== (screens.at(-1) ?? []).map(norm).join("\n")) screens.push(lines);
  }
  const merged = mergeScreens(screens, new Set(), towardTop);
  writeFileSync(join(dir, "all.txt"), `${merged.join("\n")}\n`);
  console.log(`${dir}\n글자로 읽은 이미지 ${images.length}, 이은 화면 ${screens.length}, 빠졌을 수 있는 곳 ${merged.filter((line) => line === GAP_MARK).length}`);
  return 0;
}

/** ocr 과 record --orca-scroll 이 함께 쓰는 --area, --height 를 읽는다. */
function areaOption(options: Map<string, string>): { top: number; bottom: number; height: number } | undefined {
  if (options.has("area") !== options.has("height")) throw new UsageError("--area 와 --height 는 함께 준다");
  if (!options.has("area")) return undefined;
  const [top, bottom] = numbersArg(options.get("area"), 2, "--area");
  return { top, bottom, height: numberArg(options.get("height"), "--height") };
}

/** record --orca-scroll 의 인자를 읽는다. 미러링을 건드리기 전에 모두 본다. */
function orcaScrollOptions(rest: string[], options: Map<string, string>): OrcaScrollOptions {
  if (options.has("run") || options.has("swipe") || options.has("scroll") || options.has("wait")) {
    throw new UsageError("record --orca-scroll 은 --run, --swipe, --scroll, --wait 와 함께 주지 않는다");
  }
  const [x, y, pages] = numbersArg(options.get("orca-scroll"), 3, "--orca-scroll");
  const direction = options.get("direction") ?? "up";
  if (direction !== "up" && direction !== "down") throw new UsageError(`--direction 은 up 이나 down 이다: ${direction}`);
  const o = {
    x,
    y,
    pages,
    direction: direction as "up" | "down",
    max: numberArg(rest[0], "최대 넘기기 수"),
    chunk: numberArg(options.get("chunk") ?? "10", "--chunk"),
    gap: numberArg(options.get("gap") ?? "500", "--gap"),
    fps: numberArg(options.get("fps") ?? "4", "--fps"),
    area: areaOption(options),
  };
  if (o.pages <= 0 || o.max <= 0 || o.chunk <= 0 || o.gap < 0 || o.fps <= 0) throw new UsageError("pages, 최대 넘기기 수, --chunk, --fps 는 0 보다 크고 --gap 은 0 이상이다");
  return o;
}

async function main(argv: string[]): Promise<number> {
  const { positional, options } = parseArgs(argv);
  const [command, ...rest] = positional;
  const app = options.get("app") ?? "pickle";
  if (!NAME.test(app)) throw new UsageError(`--app 은 영문 소문자, 숫자, 하이픈으로 쓴다: ${app}`);

  if (command === "ocr") {
    const direction = options.get("direction") ?? "up";
    if (direction !== "up" && direction !== "down") throw new UsageError(`--direction 은 up 이나 down 이다: ${direction}`);
    return ocr(rest[0] ?? "", areaOption(options), direction === "up");
  }
  if (command !== "call" && command !== "text" && command !== "record") throw new UsageError(`모르는 명령이다: ${command ?? "(없음)"}`);
  if (command === "call" && (rest.length === 0 || rest.length % 2 !== 0)) throw new UsageError("call 은 <도구> <JSON 인자> 짝으로 준다");
  const calls = command === "call" ? Array.from({ length: rest.length / 2 }, (_, k) => ({ name: rest[2 * k], args: JSON.parse(rest[2 * k + 1]) as Record<string, unknown> })) : [];
  const runSteps = command === "record" && options.has("run") ? parseRunSteps(options.get("run") ?? "") : undefined;
  if (runSteps && (rest.length > 0 || options.has("swipe") || options.has("scroll") || options.has("wait"))) {
    throw new UsageError("record --run 은 넘기기 횟수, --swipe, --scroll, --wait 와 함께 주지 않는다");
  }
  const orca = command === "record" && options.has("orca-scroll") ? orcaScrollOptions(rest, options) : undefined;
  const waitOnly = command === "record" && (options.has("wait") || runSteps !== undefined || orca !== undefined);
  if (command !== "call" && !waitOnly && options.has("swipe") === options.has("scroll")) throw new UsageError(`${command} 는 --swipe 와 --scroll 가운데 하나만 준다`);
  const swipe = options.has("swipe") ? numbersArg(options.get("swipe"), 3, "--swipe") : undefined;
  const scroll = options.has("scroll") ? numbersArg(options.get("scroll"), 3, "--scroll") : undefined;
  const dismiss = options.has("dismiss") ? numbersArg(options.get("dismiss"), 2, "--dismiss") : undefined;
  const area = command === "text" ? numbersArg(options.get("area"), 2, "--area") : [];
  const count = command === "call" || waitOnly ? 0 : numberArg(rest[0], command === "text" ? "최대 화면 수" : "넘기기 횟수");
  const waitSeconds = waitOnly && !runSteps && !orca ? numberArg(options.get("wait"), "--wait") : 0;
  const runTimeout = numberArg(options.get("timeout") ?? "120", "--timeout");
  const runFps = numberArg(options.get("fps") ?? "2", "--fps");
  if (runSteps && (runTimeout <= 0 || runFps <= 0)) throw new UsageError("--timeout 과 --fps 는 0 보다 크다");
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
      return await collectText(mirroir, dir, count, {
        swipe,
        scroll,
        area,
        duration,
        settle: numberArg(options.get("settle") ?? "250", "--settle"),
        dismiss,
        cover: options.get("cover"),
        pause: numberArg(options.get("pause") ?? "600", "--pause"),
        sameLimit: numberArg(options.get("same") ?? "2", "--same"),
      });
    }
    if (runSteps) return await recordRun(mirroir, runSteps, runTimeout, runFps);
    if (orca) return await recordOrcaScroll(mirroir, join(repoRoot(), ".orch/previews", app, `scroll-${stamp()}`), orca);
    return await record(mirroir, count, swipe, scroll, duration, numberArg(options.get("gap") ?? "400", "--gap"), waitSeconds);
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
