#!/usr/bin/env node
// dashboard-profile-api 가 기대는 Hermes 내부 지점이 지정한 Hermes 소스에 그대로 있는지 확인한다(ADR-088).
//
// 사용법: node scripts/checks/hermes/check-hermes-contract.ts [tag 또는 디렉터리]
// 인자가 없으면 hermes/tests/hermes_contract.py 의 HERMES_VERSION 을 상류 저장소에서 받는다.
// tag 를 주면 그 tag 를 받는다. 디렉터리를 주면 받지 않고 그 소스를 읽는다.
// 소스의 AST와 선택한 함수의 분리 실행을 검사한다. 전체 Hermes import나 의존성 설치는 하지 않는다.
// 종료 코드: 0 통과, 1 소스를 받지 못했거나 계약 테스트가 실패, 2 없는 디렉터리를 줬다.
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));

// hermes/tests/contract/ 의 계약 테스트 파일. 차례로 돌리고 처음 실패에서 멈춘다. HERMES_SOURCE 를 읽는 파일이 빠지면 test/repo/hermes-contract-tests.test.ts 가 실패한다.
export const CONTRACT_TESTS = [
  "test_hermes_contract.py",
  "test_hermes_runs_stream_contract.py",
  // 대시보드 plugin 이 새 profile 의 틀 쓰기와 설정 되돌리기를 응답을 보내기 전에 하는지 실제 미들웨어로 본다(hermes/docs/contract/profile-provisioning.md).
  "test_inline_response_contract.py",
  // 사건 실행의 도구 판정이 기대는 내장 도구 목록과 코드 실행 안의 session 전달 지점이다(ADR-20261105 / event-watch).
  "test_tool_guard_contract.py",
  // 사진 원본을 native 이미지로 넘기는 경로(도구 등록, 결과 변환, 실패 판정, 사건 필드)와 core 의 Pillow 고정이다(ADR-20261202 / attachment-inspect-tool).
  "test_attachment_native_contract.py",
  // 만든 그림 올리기가 기대는 그림 결과의 모양과 캐시 폴더, hook 의 인자 처리다(ADR-20261119 / generated-image).
  "test_generated_image_contract.py",
  // 화면 사진(browser_page_screenshot)이 기대는 MCP 그림 조각의 캐시와 native 이미지 붙이기다(agent-browser 「PR4 화면 사진」).
  "test_mcp_image_result_contract.py",
  // 찾은 주소 알리기가 기대는 두 웹 도구의 결과 모양과 결과 hook 이 받는 글이다(ADR-20261121 / found-link-image-source).
  "test_found_links_contract.py",
  // 실행기 중계가 값 표식을 받는 길(modify 병합, tool_call 중계의 hook, 닫힌 스키마 거절, MCP 인자 전달)이다(docs/features/platform/user-secret-store/design.md).
  "test_connector_credential_contract.py",
  // 개인 구독 실행의 보조 호출과 하위 에이전트가 다른 provider 로 넘어가지 않는 근거다(Claude 구독 설계 「보조 호출과 하위 에이전트」).
  "test_claude_subscription_routing_contract.py",
  // 내 파일 읽기 도구가 결과 크기를 맞추며 기대는 MCP 결과 감싸기와 크기 기준이다(docs/features/agent/file-space-read/design.md 「한 번에 읽는 양」).
  "test_mcp_result_size_contract.py",
  // 로컬 검증 스택의 슬롯들이 Codex 로그인 파일을 링크로 함께 쓰며 기대는 잠금 자리와 링크를 지키는 저장이다(infra/local/README.md 「모델 계정」).
  "test_shared_auth_link_contract.py",
  // 로컬 검증 스택이 backend 를 다시 만든 뒤 쉬는 MCP 를 Hermes 기록으로 알아보며 기대는 문구다(infra/local/stack/mcp-ready.ts 의 fosMcpState).
  "test_mcp_park_log_contract.py",
  // Control Plane 이 연결마다 목록 변경 알림을 보내며 기대는 목록 다시 읽기다(hermes/docs/contract/mcp-connectors.md 「도구 정의의 갱신」).
  "test_mcp_list_changed_contract.py",
  // 로컬 검증 스택이 공용 모델 계정의 한도를 로그인 파일에서 읽으며 기대는 상태 값과 시각 형식이다(infra/local/model-account/provider-route.ts 의 providerStates).
  "test_account_limit_contract.py",
  // 이름만 있는 기본 제공자가 기대는 답하기 전 요약 함수와 요약 설정 이름, 한도 실패 글이다(hermes/docs/contract/runs-api.md 「기본 제공자가 먼저 준비된다」).
  "test_unselected_provider.py",
  // 모델이 JSON 으로 답하는 칸의 이름이 Hermes 의 비밀값 가리기에 걸리지 않는지다(hermes/docs/contract/runs-api.md 「마지막 답의 비밀값을 가린다」).
  "test_answer_redaction_contract.py",
  // 틀린 인자 이름 안내가 기대는 도구 목록과 결과 hook 의 인자 처리다(hermes/docs/contract/tool-hooks.md).
  "test_argument_names_contract.py",
  // 대화 뒤에 혼자 도는 되돌아보기 호출을 끄는 설정 이름과 그 설정을 보는 자리다(hermes/docs/contract/settings-api.md 「대화 뒤의 되돌아보기」).
  "test_background_review_contract.py",
  // profile 틀이 이름으로 정한 검색 서비스가 검색과 본문 읽기를 모두 하는지다(hermes/docs/contract/settings-api.md 「웹 검색 서비스」).
  "test_web_backend_contract.py",
];

class Exit extends Error {
  readonly code: number;
  constructor(code: number) {
    super(`종료 코드 ${code}`);
    this.code = code;
  }
}

/** hermes_contract.py 의 상수 하나를 읽는다. */
function contract(name: string): string {
  const result = spawnSync(
    "python3",
    [
      "-I",
      "-c",
      "import sys; sys.path.insert(0, sys.argv[1]); import hermes_contract as c; print(getattr(c, sys.argv[2]))",
      join(ROOT, "hermes/tests"),
      name,
    ],
    { encoding: "utf8", stdio: ["ignore", "pipe", "inherit"] },
  );
  if (result.error || result.status !== 0) throw new Exit(result.status ?? 1);
  return result.stdout.replace(/\n+$/, "");
}

function sleep(seconds: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, seconds * 1000);
}

function fetchSource(target: string, work: string): string {
  const repository = contract("HERMES_REPOSITORY");
  const pinned = contract("HERMES_VERSION");
  const tag = target || pinned;
  const sourceDir = join(work, "hermes");
  console.log(`Hermes ${tag} 의 소스를 받는다`);
  // CI 의 필수 검사에서 돈다. 일시적인 네트워크 실패로 떨어지지 않게 세 번까지 받는다.
  for (let attempt = 1; ; attempt++) {
    const clone = spawnSync(
      "git",
      [
        "-c",
        "advice.detachedHead=false",
        "clone",
        "--quiet",
        "--depth",
        "1",
        "--branch",
        tag,
        repository,
        sourceDir,
      ],
      { stdio: "inherit" },
    );
    if (clone.status === 0) break;
    rmSync(sourceDir, { recursive: true, force: true });
    if (attempt === 3) {
      console.error(`Hermes ${tag} 의 소스를 받지 못했다`);
      throw new Exit(1);
    }
    sleep(attempt * 5);
  }
  if (tag === pinned) {
    const expected = contract("HERMES_COMMIT");
    const head = spawnSync("git", ["-C", sourceDir, "rev-parse", "HEAD"], {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "inherit"],
    });
    if (head.status !== 0) throw new Exit(head.status ?? 1);
    const actual = head.stdout.trim();
    if (actual !== expected) {
      console.error(
        `tag ${tag} 가 ${actual} 를 가리킨다. 계약의 HERMES_COMMIT 은 ${expected} 다`,
      );
      throw new Exit(1);
    }
  }
  return sourceDir;
}

function main(args: string[]): number {
  const target = args[0] ?? "";
  let work: string | null = null;
  try {
    let sourceDir: string;
    if (target !== "" && existsSync(target) && statSync(target).isDirectory()) {
      sourceDir = resolve(target);
    } else if (target.includes("/")) {
      console.error(`${target} 는 없는 디렉터리다. tag 는 / 를 담지 않는다`);
      return 2;
    } else {
      work = mkdtempSync(join(tmpdir(), "hermes-contract-"));
      sourceDir = fetchSource(target, work);
    }

    console.log(`계약을 확인할 소스: ${sourceDir}`);
    for (const pattern of CONTRACT_TESTS) {
      const result = spawnSync(
        "python3",
        [
          "-I",
          "-m",
          "unittest",
          "discover",
          "-s",
          "hermes/tests/contract",
          "-p",
          pattern,
          "-v",
        ],
        {
          cwd: ROOT,
          stdio: "inherit",
          env: {
            ...process.env,
            HERMES_SOURCE: sourceDir,
            HERMES_CONTRACT_REQUIRED: "1",
          },
        },
      );
      if (result.error || result.status !== 0) return result.status ?? 1;
    }
    return 0;
  } catch (error) {
    if (error instanceof Exit) return error.code;
    throw error;
  } finally {
    if (work) rmSync(work, { recursive: true, force: true });
  }
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
