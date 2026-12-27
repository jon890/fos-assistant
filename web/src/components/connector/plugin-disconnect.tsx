"use client";

import { useState } from "react";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { BrowserLoginNotice } from "@/components/connector/browser-login-notice";
import { OAuthRevokeNotice } from "@/components/connector/connector-oauth";
import { Notice } from "@/components/ui/notice";
import { disconnectConnection, type ConnectorSummary } from "@/lib/connection";
import type { RemainingBrowserLogin } from "@/lib/connection-browser-login";
import type { ConnectionOAuthRevoke } from "@/lib/connection-oauth";

type Done = {
  revoke: ConnectionOAuthRevoke | null;
  provider: string | null;
  browserLogin: RemainingBrowserLogin | null;
};

/**
 * 「외부 서비스 연결」 목록의 플러그인 「끊기」 다. 연결 하나의 화면의 「연결 해제」 와 같은 API(`DELETE /api/connections/{id}`)를
 * 쓰고 결과도 같게 다룬다(chat-service-connection spec REQ4 의 「플러그인의 「끊기」 는 지금 해제다」). 목록에서 한 번에 누르지 않게
 * 저장한 로그인의 「끊기」 와 같은 확인 창을 거친다. 끝나면 `onChanged` 로 목록을 다시 읽는다.
 */
export function usePluginDisconnect(onChanged: () => void) {
  const [confirming, setConfirming] = useState<ConnectorSummary | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<Done | null>(null);

  async function disconnect(connector: ConnectorSummary) {
    setBusy(true);
    setError(null);
    setDone(null);
    const result = await disconnectConnection(connector.id);
    setBusy(false);
    setConfirming(null);
    onChanged();
    if (!result.ok) {
      // 붙은 에이전트에서 떼다 멈춘 해제는 연결을 준비 중으로 남긴다. 다시 누르면 남은 것부터 이어서 뗀다.
      setError(
        result.code === "CONNECTOR_OPERATION_FAILED"
          ? `${connector.title} 끊기가 끝나지 않았어요. 다시 끊기를 눌러 주세요.`
          : result.message,
      );
      return;
    }
    setDone({
      revoke: result.data.oauthRevoke,
      provider: connector.oauth?.provider ?? null,
      browserLogin: result.data.browserLogin,
    });
  }

  /** 새로 읽은 저장한 로그인 이름이다. 거기 없는 로그인은 지워진 것이라 안내에서 빼고, 하나도 없으면 안내를 거둔다. */
  function loginsRead(names: string[]) {
    setDone((current) => {
      if (current?.browserLogin?.status !== "REMAINS") return current;
      const siteNames = current.browserLogin.siteNames.filter((name) =>
        names.includes(name),
      );
      return {
        ...current,
        browserLogin:
          siteNames.length > 0 ? { ...current.browserLogin, siteNames } : null,
      };
    });
  }

  const view = (
    <>
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      {done?.revoke ? (
        <OAuthRevokeNotice revoke={done.revoke} provider={done.provider} />
      ) : null}
      <BrowserLoginNotice login={done?.browserLogin} />
      {confirming ? (
        <DeleteBrowserDialog
          title={`${confirming.title} 연결을 끊을까요?`}
          description="이 서비스에 연결한 값을 지우고, 이 연결을 쓰던 에이전트에서도 떼요. 다시 쓰려면 대화에서 다시 연결해 주세요."
          confirmLabel="끊기"
          busyLabel="끊는 중…"
          busy={busy}
          onCancel={() => setConfirming(null)}
          onConfirm={() => void disconnect(confirming)}
        />
      ) : null}
    </>
  );
  return { ask: setConfirming, busy, view, loginsRead };
}
