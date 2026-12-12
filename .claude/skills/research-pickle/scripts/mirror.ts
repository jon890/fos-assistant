#!/usr/bin/env node
// iPhone 미러링 창을 찍고, 아이폰 앱을 짧은 입력으로 조작한다. research-pickle 스킬의 1단계가 쓴다.
//
// 사용법: node .claude/skills/research-pickle/scripts/mirror.ts <명령> [인자] [--app <이름>]
//   see <이름> [--wait <ms>]        잠깐 기다린 뒤 창을 찍어 .orch/previews/<앱>/<이름>.jpg 에 저장한다(기본 800ms)
//   tap <x> <y>                     40ms 만 누른다. 길게 누르기로 잡히지 않는다
//   wheel <x> <y> <px> <횟수>       픽셀 단위 연속 휠. 음수 px 면 아래 내용으로 넘어간다. -60 을 9회면 대략 한 화면이다
//   swipe <x1> <y1> <x2> <y2> <ms>  느리게 끈다
//   flick <x1> <y1> <x2> <y2>       빠르게 끈다. Pickle 채팅과 목록에서는 움직이지 않았다
//   trackpad <x> <y> <dy> [<걸음 수>]  트랙패드 두 손가락 쓸기를 흉내 낸다. 양수 dy 면 위쪽(예전) 내용이 나온다(기본 30걸음, 30ms 간격)
//   key <keycode> [cmd]             키 하나를 보낸다. cmd 를 주면 Command 를 함께 누른다
//   loop <초> [--every <초>]        사용자가 직접 넘기는 동안 주기적으로 찍고(기본 2초), 거의 같은 화면은 지운다
//   frames <영상> [--fps <값>]      화면 녹화에서 ffmpeg 로 프레임을 뽑고(기본 0.5), 거의 같은 화면은 지운다
//   window                          미러링 창의 자리와 크기(point)를 보인다
//   diffs <이미지> <이미지> [...]    이웃한 두 이미지마다 픽셀 평균 차이를 한 줄씩 보인다(이미지가 n 장이면 n-1 줄)
//
// 좌표는 미러링 창 왼쪽 위 기준이고, see 가 저장한 캡처(scale 1)의 픽셀 좌표와 같다.
// 캡처와 프레임은 저장소 root 의 .orch/previews/<앱>/ 에 둔다. 커밋하지 않는 자리다.
// 입력 명령은 scripts/mirror.swift 를 .omc/cache/research-pickle/mirror 로 컴파일해 부른다. 원본이 바뀌면 다시 컴파일한다.
// "거의 같은 화면" 은 바로 앞에 남긴 캡처와 mirror.swift diff 의 픽셀 평균 차이가 1 미만인 것이다(위의 상태 막대와 아래 탭 막대는 빼고 비교한다).
// 실측(2026-12-06): 같은 화면을 시간을 두고 찍으면 0.04 이하, 내용이 다른 화면은 5 이상이었다.
//
// 종료 코드: 0 성공, 1 실행 실패(캡처, 컴파일, ffmpeg), 2 사용법 오류나 미러링 창 없음.
import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const BUNDLE_ID = "com.apple.ScreenContinuity";
const SCRIPT_DIR = dirname(fileURLToPath(import.meta.url));
const NAME = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;

class UsageError extends Error {}

function repoRoot(): string {
  const result = spawnSync("git", ["rev-parse", "--show-toplevel"], { cwd: SCRIPT_DIR, encoding: "utf8" });
  if (result.status !== 0) throw new Error("저장소 root 를 찾지 못했다");
  return result.stdout.trim();
}

function sleep(ms: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

/** `--키 값` 꼴의 옵션을 떼어 내고 나머지 위치 인자를 돌려준다. */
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

function nameArg(value: string | undefined, what: string): string {
  if (!value || !NAME.test(value)) throw new UsageError(`${what} 은 영문 소문자, 숫자, 하이픈으로 쓴다: ${value ?? "(없음)"}`);
  return value;
}

function numberArg(value: string | undefined, what: string): number {
  const n = Number(value);
  if (value === undefined || !Number.isFinite(n)) throw new UsageError(`${what} 이 숫자가 아니다: ${value ?? "(없음)"}`);
  return n;
}

/** mirror.swift 를 컴파일한 실행 파일 경로를 돌려준다. 원본이 더 새것이면 다시 컴파일한다. */
function mirrorBinary(root: string): string {
  const source = join(SCRIPT_DIR, "mirror.swift");
  const binary = join(root, ".omc/cache/research-pickle/mirror");
  if (existsSync(binary) && statSync(binary).mtimeMs >= statSync(source).mtimeMs) return binary;
  mkdirSync(dirname(binary), { recursive: true });
  const result = spawnSync("swiftc", ["-O", source, "-o", binary], { stdio: "inherit" });
  if (result.status !== 0) throw new Error("mirror.swift 컴파일에 실패했다. Xcode Command Line Tools 의 swiftc 가 있는지 본다");
  return binary;
}

function runMirror(root: string, args: string[]): number {
  const result = spawnSync(mirrorBinary(root), args, { stdio: "inherit" });
  return result.status ?? 1;
}

/** orca computer 로 미러링 창을 찍어 dest 에 복사한다. 실패하면 오류 문구를 돌려준다. */
function capture(dest: string): string | undefined {
  const result = spawnSync("orca", ["computer", "get-app-state", "--app", BUNDLE_ID, "--json", "--screenshot-scale", "1", "--screenshot-format", "jpeg"], { encoding: "utf8", maxBuffer: 32 * 1024 * 1024 });
  if (result.status !== 0 && !result.stdout) return `orca computer 실행 실패: ${result.stderr.trim() || result.error?.message}`;
  let parsed: { error?: unknown; result?: { screenshot?: { path?: string } } };
  try {
    parsed = JSON.parse(result.stdout);
  } catch {
    return `orca computer 출력을 읽지 못했다: ${result.stdout.slice(0, 200)}`;
  }
  const shot = parsed.result?.screenshot?.path;
  if (!shot) return `캡처가 없다: ${JSON.stringify(parsed.error ?? parsed).slice(0, 300)}`;
  mkdirSync(dirname(dest), { recursive: true });
  copyFileSync(shot, dest);
  return undefined;
}

/** 바로 앞에 남긴 캡처와 픽셀 평균 차이가 1 미만인 jpg 를 지우고 남긴 수와 지운 수를 돌려준다. */
function dropNearDuplicates(root: string, dir: string): { kept: number; removed: number } {
  const binary = mirrorBinary(root);
  let previous: string | undefined;
  let kept = 0;
  let removed = 0;
  for (const file of readdirSync(dir).filter((f) => f.endsWith(".jpg")).sort()) {
    const current = join(dir, file);
    if (previous) {
      const result = spawnSync(binary, ["diff", previous, current], { encoding: "utf8" });
      const diff = Number(result.stdout.trim());
      if (result.status !== 0 || !Number.isFinite(diff)) throw new Error(`화면 비교에 실패했다: ${result.stderr.trim()}`);
      if (diff < 1) {
        rmSync(current);
        removed++;
        continue;
      }
    }
    previous = current;
    kept++;
  }
  return { kept, removed };
}

function stamp(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
}

function main(argv: string[]): number {
  const { positional, options } = parseArgs(argv);
  const [command, ...rest] = positional;
  const root = repoRoot();
  const app = nameArg(options.get("app") ?? "pickle", "--app");
  const previews = join(root, ".orch/previews", app);

  switch (command) {
    case "see": {
      const dest = join(previews, `${nameArg(rest[0], "저장 이름")}.jpg`);
      sleep(numberArg(options.get("wait") ?? "800", "--wait"));
      const error = capture(dest);
      if (error) {
        console.error(error);
        return 1;
      }
      console.log(dest);
      return 0;
    }
    case "tap":
    case "wheel":
    case "trackpad":
    case "swipe":
    case "flick":
    case "key":
    case "window":
      return runMirror(root, [command, ...rest]);
    case "diffs": {
      if (rest.length < 2) throw new UsageError("diffs 는 이미지를 두 장 이상 받는다");
      const binary = mirrorBinary(root);
      for (let k = 1; k < rest.length; k++) {
        const result = spawnSync(binary, ["diff", rest[k - 1], rest[k]], { encoding: "utf8" });
        const diff = Number(result.stdout.trim());
        if (result.status !== 0 || !Number.isFinite(diff)) throw new Error(`화면 비교에 실패했다(${rest[k - 1]}, ${rest[k]}): ${result.stderr.trim()}`);
        console.log(diff);
      }
      return 0;
    }
    case "loop": {
      const seconds = numberArg(rest[0], "초");
      const every = numberArg(options.get("every") ?? "2", "--every");
      const dir = join(previews, `loop-${stamp()}`);
      const end = Date.now() + seconds * 1000;
      let n = 0;
      let failures = 0;
      while (Date.now() < end) {
        const started = Date.now();
        if (capture(join(dir, `${String(n).padStart(4, "0")}.jpg`))) failures++;
        else n++;
        sleep(Math.max(0, every * 1000 - (Date.now() - started)));
      }
      if (n === 0) {
        console.error(`한 장도 찍지 못했다(실패 ${failures}번). 미러링 창이 떠 있는지 본다`);
        return 1;
      }
      const { kept, removed } = dropNearDuplicates(root, dir);
      console.log(`${dir}\n찍음 ${n}, 남김 ${kept}, 같은 화면이라 지움 ${removed}, 실패 ${failures}`);
      return 0;
    }
    case "frames": {
      const video = rest[0];
      if (!video || !existsSync(video)) throw new UsageError(`영상 파일이 없다: ${video ?? "(없음)"}`);
      const fps = numberArg(options.get("fps") ?? "0.5", "--fps");
      const label = basename(video).replace(/\.[^.]+$/, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "") || "video";
      const dir = join(previews, `video-${label}-${stamp()}`);
      mkdirSync(dir, { recursive: true });
      const result = spawnSync("ffmpeg", ["-loglevel", "error", "-i", video, "-vf", `fps=${fps}`, "-q:v", "3", join(dir, "%04d.jpg")], { stdio: "inherit" });
      if (result.status !== 0) {
        console.error("ffmpeg 가 실패했다. 설치돼 있는지와 영상 형식을 본다");
        return 1;
      }
      const { kept, removed } = dropNearDuplicates(root, dir);
      console.log(`${dir}\n남김 ${kept}, 같은 화면이라 지움 ${removed}`);
      return 0;
    }
    default:
      throw new UsageError(`모르는 명령이다: ${command ?? "(없음)"}`);
  }
}

try {
  process.exitCode = main(process.argv.slice(2));
} catch (error) {
  if (error instanceof UsageError) {
    // 사용법의 원본은 이 파일의 머리 주석이다. 두 곳에 같은 글을 두지 않으려고 주석을 그대로 보인다.
    const header = readFileSync(fileURLToPath(import.meta.url), "utf8").split("\n").slice(1).filter((line, i, all) => all.slice(0, i + 1).every((l) => l.startsWith("//")));
    console.error(`${error.message}\n\n${header.map((line) => line.replace(/^\/\/ ?/, "")).join("\n")}`);
    process.exitCode = 2;
  } else {
    console.error(error instanceof Error ? error.message : error);
    process.exitCode = 1;
  }
}
