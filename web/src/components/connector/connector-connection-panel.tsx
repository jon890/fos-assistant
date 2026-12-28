"use client";

import { useEffect, useState } from "react";
import {
  ConnectionLoadFailed,
  ConnectionLoading,
  ConnectionSummary,
} from "@/components/connector/connection-summary";
import { BrowserLoginNotice } from "@/components/connector/browser-login-notice";
import { COMPACT_BUTTON } from "@/components/connector/compact-button";
import { ConnectionEntryFold } from "@/components/connector/connection-entry-fold";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { BoundAgents } from "@/components/connector/connector-bound-agents";
import { ConnectorConnectedNotice } from "@/components/connector/connector-connected-notice";
import { ScheduledTaskNotice } from "@/components/connector/scheduled-task-notice";
import { ConnectorHeading } from "@/components/connector/connector-identity";
import { ConnectorChanges } from "@/components/connector/connector-changes";
import { ConnectorCompanions } from "@/components/connector/connector-companions";
import { ConnectionAbilities } from "@/components/connector/connection-abilities";
import { SecretNotice } from "@/components/connector/secret-notice";
import { useConnectionPoll } from "@/components/connector/use-binding-poll";
import { ConnectorFieldInput } from "@/components/connector/connector-field-input";
import {
  OAuthConnect,
  OAuthNotices,
  oauthStartValues,
  useOAuthNotices,
  oauthMethodLabel,
} from "@/components/connector/connector-oauth";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { CONNECTION_BACK, ConnectorNotFound } from "./connector-not-found";
import {
  CONNECTOR_ID_PATTERN,
  checkConnection,
  disconnectConnection,
  readConnection,
  readOptions,
  registerConnection,
  type ConnectionAttachment,
  type ConnectionFailure,
  type ConnectorConnection,
  type ConnectorField,
  type ConnectorOption,
} from "@/lib/connection";
import {
  oauthButtonOnly,
  oauthFailureMessage,
  providerName,
  safeAuth,
  startOAuth,
  type OAuthOutcome,
} from "@/lib/connection-oauth";
import { fetchLoaded, type Loaded } from "@/lib/connection-load";

type PanelAction = "save" | "check" | "disconnect" | "oauth";
type Pending = PanelAction | `options:${string}` | null;

export function ConnectorConnectionPanel({
  id,
  admin,
  oauthResult,
}: {
  id: string;
  /** 관리자에게만 단추 연결 설정 안내를 보인다. */
  admin: boolean;
  /** 서비스 화면에서 돌아온 결과다. 돌아오는 화면이 주소 검색어로 넘긴다. */
  oauthResult: { outcome: OAuthOutcome; reason: string | null } | null;
}) {
  const [loaded, setLoaded] = useState<Loaded>({ kind: "loading" });
  const notices = useOAuthNotices(id, oauthResult);
  const [values, setValues] = useState(notices.restored);
  const [options, setOptions] = useState<Record<string, ConnectorOption[]>>({});
  const [pending, setPending] = useState<Pending>(null);
  const [error, setError] = useState<string | ConnectionFailure | null>(null);
  // 단추 연결을 마치고 돌아왔으면 막 연결한 것으로 보고 저절로 붙은 곳을 알린다.
  const [justConnected, setJustConnected] = useState(
    oauthResult?.outcome === "CONNECTED",
  );
  // 마지막 등록이나 확인 응답이 붙였다는 결과다. 단추 연결의 돌아오기는 응답에 없어 연결을 다시 읽은 바인딩으로 정한다.
  // 붙이지 못한 결과는 쥐지 않는다. 서버가 다시 붙이면 다시 읽은 연결에서 사라져야 한다.
  const [attachment, setAttachment] = useState<ConnectionAttachment | null>(
    null,
  );
  const [noticeClosed, setNoticeClosed] = useState(false);
  // 저장에 성공할 때마다 입력 칸 접기를 새로 그려, 펼쳐 둔 「값 바꾸기」 도 다시 접는다.
  const [saveRound, setSaveRound] = useState(0);
  const busy = pending !== null;

  const validId = CONNECTOR_ID_PATTERN.test(id);

  useEffect(() => {
    // 형식이 틀린 id 로는 서버를 부르지 않는다.
    if (validId) void fetchLoaded(id).then(setLoaded);
  }, [id, validId]);

  useConnectionPoll(id, validId, loaded, busy, setLoaded);

  if (!validId || loaded.kind === "notFound") return <ConnectorNotFound />;
  if (loaded.kind === "loading") return <ConnectionLoading />;
  if (loaded.kind === "failed")
    return (
      <ConnectionLoadFailed id={id} failed={loaded} onLoaded={setLoaded} />
    );

  const { connector, connection } = loaded;
  const available = connector?.available === true;
  const fields = available ? connector.fields : [];
  const oauth = available ? connector.oauth : null;
  const auth = safeAuth(connection.auth);
  // 단추를 쓸 수 있으면 단추가 대신하는 칸을 「직접 입력」 아래 접는다.
  const folded = new Set(oauth?.ready ? oauth.fields : []);
  // 단추로만 연결하는 플러그인은 값을 저장해 연결할 수 없어 「직접 입력」 과 저장 단추를 그리지 않는다.
  const buttonOnly = oauthButtonOnly(oauth);
  // 넣을 값이 없는 플러그인은 「연결하기」 하나로 끝난다. 연결된 뒤에는 바꿀 값이 없어 단추를 그리지 않는다.
  const noFields = available && fields.length === 0;
  const title = connector?.title ?? id;
  const secretsFilled = fields
    .filter((field) => field.secret)
    .every((field) => values[field.key]?.trim());
  const complete = fields.every(
    (field) => !field.required || values[field.key]?.trim(),
  );
  const buttonFields = fields.filter((field) => !folded.has(field.key));
  const manualFields = fields.filter(
    (field) => folded.size === 0 || folded.has(field.key),
  );
  const startValues = oauthStartValues(buttonFields, values, connection);
  const canStart = buttonFields.every(
    (field) => !field.required || startValues[field.key],
  );

  /** 단추 밖 칸 값만 보내고 받은 로그인 주소로 이 창을 보낸다. */
  async function connectWithOAuth() {
    if (busy || !canStart) return;
    setPending("oauth");
    setError(null);
    notices.setReturned(null);
    notices.setRevoke(null);
    notices.remember(buttonFields, startValues);
    const started = await startOAuth(id, startValues);
    if (!started.ok) {
      setPending(null);
      return setError(oauthFailureMessage(oauth, started));
    }
    window.location.assign(started.data.authorizeUrl);
  }

  function setField(field: ConnectorField, value: string) {
    setValues((current) => {
      const next = { ...current, [field.key]: value };
      // 비밀 칸이 바뀌면 그 값으로 불러온 선택지와 고른 값이 낡는다.
      if (field.secret) {
        for (const other of fields) if (other.hasOptions) next[other.key] = "";
      }
      return next;
    });
    if (field.secret) setOptions({});
  }

  /** 선택지를 부르는 요청에는 선택지 칸을 뺀 입력값만 싣는다. */
  function inputValues(): Record<string, string> {
    const result: Record<string, string> = {};
    for (const field of fields) {
      const value = values[field.key]?.trim();
      if (value && !field.hasOptions) result[field.key] = value;
    }
    return result;
  }

  async function loadOptions(field: ConnectorField) {
    if (busy || !secretsFilled) return;
    setPending(`options:${field.key}`);
    setError(null);
    const result = await readOptions(id, field.key, inputValues());
    setPending(null);
    if (!result.ok) {
      setValues((current) => {
        const next = { ...current };
        for (const other of fields)
          if (other.secret || other.hasOptions) next[other.key] = "";
        return next;
      });
      setOptions({});
      setError(result.message);
      return;
    }
    setOptions((current) => ({ ...current, [field.key]: result.data }));
    setValues((current) => ({
      ...current,
      [field.key]:
        field.autoSelectSingle && result.data.length === 1
          ? result.data[0].value
          : "",
    }));
    if (result.data.length === 0)
      setError("고를 수 있는 항목이 없어요. 입력한 값을 확인해 주세요.");
  }

  async function save(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // 저장 단추가 없어도 칸에서 Enter 를 누르면 폼이 제출된다.
    if (busy || !complete || buttonOnly) return;
    const submitted: Record<string, string> = {};
    for (const field of fields) {
      const value = values[field.key]?.trim();
      if (value) submitted[field.key] = value;
    }
    // 비밀 원문은 보낸 직후 화면에서 비운다.
    setValues((current) => {
      const next = { ...current };
      for (const field of fields)
        if (field.secret || field.hasOptions) next[field.key] = "";
      return next;
    });
    setOptions({});
    setPending("save");
    setError(null);
    const result = await registerConnection(id, submitted);
    setPending(null);
    if (!result.ok) return setError(result);
    setSaveRound((round) => round + 1);
    showConnected(result.data);
  }

  /** 새 연결 상태를 그린다. 저절로 붙인 결과를 맨 위 안내로 다시 연다. */
  function showConnected(next: ConnectorConnection) {
    if (next.status === "READY" && connection.status !== "READY") {
      setJustConnected(true);
    }
    setAttachment(
      next.attachment?.status === "FAILED" ? null : next.attachment,
    );
    setNoticeClosed(false);
    setLoaded({ kind: "ready", connector, connection: next });
  }

  async function act(kind: "check" | "disconnect") {
    if (busy) return;
    setPending(kind);
    setError(null);
    notices.setReturned(null);
    notices.setRevoke(null);
    const result = await (kind === "check"
      ? checkConnection(id)
      : disconnectConnection(id));
    if (
      !result.ok &&
      kind === "disconnect" &&
      result.code === "CONNECTOR_OPERATION_FAILED"
    ) {
      // 붙은 에이전트에서 떼다 멈춘 해제는 연결을 준비 중으로 남긴다. 다시 누르면 남은 것부터 이어서 뗀다.
      const fresh = await readConnection(id);
      setPending(null);
      if (fresh.ok) {
        setLoaded({ kind: "ready", connector, connection: fresh.data });
        if (fresh.data.status === "PENDING") {
          return setError("해제가 끝나지 않았어요. 다시 해제를 눌러 주세요.");
        }
      }
      return setError(result.message);
    }
    if (!result.ok && kind === "check") {
      // 확인이 실패하면 서버가 연결을 준비 중으로 저장할 수 있으므로 오류 코드와 관계없이 상태를 다시 읽는다.
      const fresh = await readConnection(id);
      setPending(null);
      if (fresh.ok) {
        setLoaded({ kind: "ready", connector, connection: fresh.data });
      }
      return setError(
        result.code === "CONNECTOR_NOT_CONNECTED" && !buttonOnly
          ? noFields
            ? "「연결하기」를 다시 눌러 주세요."
            : "값을 다시 입력해 연결해 주세요."
          : oauthFailureMessage(oauth, result),
      );
    }
    setPending(null);
    if (!result.ok) return setError(result.message);
    if (kind === "check") showConnected(result.data);
    else {
      notices.setRevoke(result.data.oauthRevoke);
      setAttachment(null);
      setJustConnected(false);
      setLoaded({ kind: "ready", connector, connection: result.data });
    }
  }

  const status = connection.status;
  const renderField = (field: ConnectorField) => (
    <ConnectorFieldInput
      key={field.key}
      field={field}
      value={values[field.key] ?? ""}
      options={options[field.key]}
      busy={busy}
      loading={pending === `options:${field.key}`}
      canLoad={secretsFilled}
      onChange={(value) => setField(field, value)}
      onLoadOptions={() => void loadOptions(field)}
    />
  );
  const manualSubmit = (
    <Button
      type="submit"
      className={COMPACT_BUTTON}
      disabled={busy || !complete}
      loading={pending === "save"}
      loadingText="연결하는 중…"
    >
      {status === "DISCONNECTED" || noFields ? "연결하기" : "값 바꾸기"}
    </Button>
  );

  return (
    <PageFrame title={title} back={CONNECTION_BACK}>
      {noticeClosed ? null : (
        <ConnectorConnectedNotice
          status={status}
          available={available}
          bindings={connection.bindings}
          attachment={attachment ?? connection.attachment}
          justConnected={justConnected}
          startUseCase={connector?.startUseCase ?? null}
          needsShell={connector?.needsShell === true}
          busy={busy}
          checking={pending === "check"}
          onRetry={() => void act("check")}
          onClose={() => {
            setNoticeClosed(true);
            setJustConnected(false);
            setAttachment(null);
          }}
        />
      )}
      <ScheduledTaskNotice tasks={connection.scheduledTasks} />
      <Card>
        {connector ? (
          <CardHeader>
            <ConnectorHeading connector={connector} title={title} />
          </CardHeader>
        ) : null}
        <CardContent className="space-y-5">
          <ConnectionSummary
            fields={fields}
            connection={connection}
            replaceableKeys={new Set(oauth?.fields ?? [])}
            byButton={auth.method === "oauth"}
            method={oauth ? oauthMethodLabel(auth) : null}
          />
          <OAuthNotices
            returned={notices.returned}
            revoke={notices.revoke}
            provider={oauth?.provider ?? auth.provider}
            oauth={oauth}
            canRetry={oauth?.ready === true}
            busy={busy || !canStart}
            onRetry={() => void connectWithOAuth()}
          />
          <BrowserLoginNotice login={connection.browserLogin} />
          {!available ? (
            <Notice variant="info" role="status">
              지금은 쓸 수 없어요. 연결을 해제할 수만 있어요.
            </Notice>
          ) : null}
          {status !== "DISCONNECTED" ? (
            <BoundAgents bindings={connection.bindings} />
          ) : null}
          {available ? (
            <form onSubmit={save} className="space-y-3">
              {oauth?.ready ? buttonFields.map(renderField) : null}
              {oauth ? (
                <OAuthConnect
                  oauth={oauth}
                  auth={auth}
                  status={status}
                  admin={admin}
                  busy={busy}
                  starting={pending === "oauth"}
                  canStart={canStart}
                  onStart={() => void connectWithOAuth()}
                />
              ) : null}
              {oauth?.ready ? (
                <SecretNotice
                  secretCopied={connection.secretCopied}
                  provider={providerName(oauth.provider)}
                />
              ) : null}
              {buttonOnly || (noFields && status === "READY") ? null : (
                <ConnectionEntryFold
                  key={saveRound}
                  byButton={folded.size > 0}
                  folded={status === "READY" && !auth.reconnectRequired}
                >
                  {manualFields.map(renderField)}
                  {manualFields.some((field) => field.secret) ? (
                    <SecretNotice secretCopied={connection.secretCopied} />
                  ) : null}
                  {manualSubmit}
                </ConnectionEntryFold>
              )}
            </form>
          ) : null}
          {available && status !== "DISCONNECTED" ? (
            <Button
              disabled={busy}
              variant="outline"
              className={COMPACT_BUTTON}
              onClick={() => void act("check")}
              loading={pending === "check"}
              loadingText="확인하는 중…"
            >
              연결 다시 확인
            </Button>
          ) : null}
          <ConnectionAbilities
            connector={connector}
            connection={connection}
            attachment={attachment ?? connection.attachment}
            reconnectRequired={auth.reconnectRequired}
          />
          <ConnectorCompanions companions={connector?.companions ?? []} />
          <ConnectorChanges connector={connector} title={title} />
          {status !== "DISCONNECTED" ? (
            <Button
              disabled={busy}
              variant="destructive"
              className={COMPACT_BUTTON}
              onClick={() => void act("disconnect")}
              loading={pending === "disconnect"}
              loadingText="해제하는 중…"
            >
              연결 해제
            </Button>
          ) : null}
          {error ? (
            <Notice variant="error" role="alert">
              {typeof error === "string" ? error : error.message}
            </Notice>
          ) : null}
        </CardContent>
      </Card>
    </PageFrame>
  );
}
