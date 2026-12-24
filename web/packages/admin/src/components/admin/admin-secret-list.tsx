"use client";

import { useEffect, useState } from "react";
import { Notice } from "@fos/shared/components/ui/notice.tsx";
import { describeAdminError } from "@fos/shared/components/error-message.ts";
import { VapidSecretRow } from "./vapid-secret-row.tsx";
import { ConnectorOAuthSecrets } from "./connector-oauth-secrets.tsx";
import {
  deleteVapid,
  regenerateVapid,
  fetchServerSecrets,
  type ServerSecretOverview,
} from "../../lib/server-secret-api.ts";

/** 상태를 읽는다. 읽지 못하면 `null` 이다. */
async function readOverview(): Promise<ServerSecretOverview | null> {
  try {
    const response = await fetchServerSecrets();
    return response.ok
      ? ((await response.json()) as ServerSecretOverview)
      : null;
  } catch {
    return null;
  }
}

/** 실패한 응답을 관리 화면 문구로 바꾼다. */
async function failureOf(response: Response): Promise<string> {
  const payload = (await response.json().catch(() => ({}))) as {
    code?: string;
    message?: string;
  };
  return describeAdminError(
    payload.code ?? "INTERNAL_ERROR",
    payload.message ?? "요청을 처리하지 못했어요.",
  );
}

/**
 * 관리자 「서버 비밀값」 화면이다. 비밀 원문은 보이지 않는다(서버 비밀값 스펙 REQ2, REQ3).
 */
export function AdminSecretList() {
  const [overview, setOverview] = useState<ServerSecretOverview | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  function apply(next: ServerSecretOverview | null) {
    if (next === null) setLoadError(true);
    else {
      setOverview(next);
      setLoadError(false);
    }
  }

  useEffect(() => {
    void readOverview().then(apply);
  }, []);

  async function changeVapid(call: () => Promise<Response>) {
    setBusy(true);
    setError(null);
    try {
      const response = await call();
      if (!response.ok) setError(await failureOf(response));
    } catch {
      setError("요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.");
    }
    apply(await readOverview());
    setBusy(false);
  }

  return (
    <div className="mx-auto w-full max-w-3xl">
      <h1 className="mb-4 text-xl font-semibold">서버 비밀값</h1>
      {loadError && overview === null ? (
        <Notice variant="error" role="alert">
          서버 비밀값을 읽지 못했어요. 화면을 다시 열어 주세요.
        </Notice>
      ) : overview === null ? (
        <p className="text-sm text-muted-foreground">불러오는 중…</p>
      ) : (
        <div className="space-y-3">
          {overview.storeAvailable ? null : (
            <Notice variant="error" role="alert">
              KEK 가 없어 저장할 수 없습니다
            </Notice>
          )}
          <VapidSecretRow
            vapid={overview.vapid}
            storeAvailable={overview.storeAvailable}
            busy={busy}
            onRegenerate={(subject) =>
              changeVapid(() =>
                regenerateVapid(subject, overview.vapid.publicKey),
              )
            }
            onDelete={() => changeVapid(deleteVapid)}
          />
        </div>
      )}
      {error ? (
        <Notice variant="error" role="alert" className="mt-3">
          {error}
        </Notice>
      ) : null}
      {overview ? (
        // 위 줄들의 결과와 오류 안내가 그 줄 바로 아래 남도록 단추 연결 구역은 안내 뒤에 둔다.
        <div className="mt-3">
          <ConnectorOAuthSecrets />
        </div>
      ) : null}
    </div>
  );
}
