"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { describeFailure } from "@/components/error-message";
import { Notice } from "@/components/ui/notice";
import { withParticle } from "@/lib/korean-particle";
import { importWorkspaceFile, type WorkspaceImport } from "@/lib/workspace-api";

/**
 * 가져오기 실패의 안내다(스펙 workspace REQ21). 문구는 `docs/features/agent/workspace/flow.md` 의 「파일 공간」 이 갖는다.
 * 오류 코드는 그리지 않는다. 같은 코드라도 대화의 「보관」 과 말이 달라 이 화면의 문구를 따로 둔다.
 */
const IMPORT_ERRORS: Record<string, string> = {
  ARTIFACT_VAULT_UNSUPPORTED: "내 파일로 가져올 수 없는 형식이에요.",
  WORKSPACE_ENTRY_NOT_FOUND:
    "파일을 찾을 수 없어요. 지워졌거나 읽을 수 없는 파일이에요.",
  WORKSPACE_IMPORT_TOO_LARGE: "25MB가 넘는 파일은 내 파일로 가져올 수 없어요.",
  ARTIFACT_VAULT_FULL:
    "내 파일 용량이 가득 찼어요. 안 쓰는 파일을 지운 뒤 다시 가져와 주세요.",
  ARTIFACT_VAULT_UNAVAILABLE:
    "지금은 가져올 수 없어요. 다른 파일을 가져오는 중이면 끝난 뒤 다시 눌러 주세요.",
};

/** 화면에 남기는 결과 한 건이다. `dir` 은 누른 목록의 디렉터리라 다른 디렉터리로 가면 보이지 않는다. */
type Outcome = { dir: string; name: string } & (
  { ok: true; data: WorkspaceImport } | { ok: false; text: string }
);

/**
 * 작업 폴더의 줄을 「내 파일」 로 가져온다. 한 번에 하나만 보낸다.
 * 서버도 가져오기를 하나씩만 돌리므로, 화면이 연달아 보내면 두 번째가 바로 거절될 뿐이다.
 */
export function useEntryImport(dir: string) {
  const [busy, setBusy] = useState<string | null>(null);
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  // 렌더를 기다리지 않고 두 번째 누름을 막아야 하므로 state 가 아니라 ref 다.
  const locked = useRef(false);

  const run = async (target: string, name: string) => {
    if (locked.current) return;
    locked.current = true;
    setBusy(target);
    setOutcome(null);
    try {
      const response = await importWorkspaceFile(target);
      if (response.ok) {
        const data = (await response.json()) as WorkspaceImport;
        setOutcome({ dir, name, ok: true, data });
      } else {
        const text = await describeFailure(response, IMPORT_ERRORS);
        setOutcome({ dir, name, ok: false, text });
      }
    } catch {
      setOutcome({ dir, name, ok: false, text: "가져오지 못했어요." });
    } finally {
      locked.current = false;
      setBusy(null);
    }
  };

  return {
    busy,
    outcome: outcome?.dir === dir ? outcome : null,
    run: (target: string, name: string) => void run(target, name),
  };
}

/** 가져오기의 결과 안내다. 가져왔으면 그 파일을 「내 파일」 에서 여는 링크를 준다. */
export function ImportNotice({ outcome }: { outcome: Outcome | null }) {
  if (outcome === null) return null;
  if (!outcome.ok)
    return (
      <Notice variant="error" role="alert">
        {outcome.text}
      </Notice>
    );
  return (
    <Notice variant="success" role="status">
      <p className="break-all">
        {outcome.data.already
          ? `${withParticle(outcome.name, "은", "는")} 이미 내 파일에 있어요.`
          : `${withParticle(outcome.name, "을", "를")} 내 파일로 가져왔어요.`}
      </p>
      <Link
        href={`/files?item=${outcome.data.id}`}
        prefetch={false}
        className="underline"
      >
        내 파일에서 보기
      </Link>
    </Notice>
  );
}
