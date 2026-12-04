"use client";

import { useEffect, useState } from "react";
import {
  ConnectionLoadFailed,
  ConnectionLoading,
  ConnectionSummary,
} from "@/components/connector/connection-summary";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { BoundAgents } from "@/components/connector/connector-bound-agents";
import { ConnectorConnectedNotice } from "@/components/connector/connector-connected-notice";
import { ScheduledTaskNotice } from "@/components/connector/scheduled-task-notice";
import { ConnectorHeading } from "@/components/connector/connector-identity";
import { ConnectorChanges } from "@/components/connector/connector-changes";
import { ConnectorGrants } from "@/components/connector/connector-grants";
import { ConnectorToolsSection } from "@/components/connector/connector-tools";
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
  type AutoSpecialist,
  type ConnectionFailure,
  type ConnectorConnection,
  type ConnectorField,
  type ConnectorOption,
} from "@/lib/connection";
import {
  safeAuth,
  startOAuth,
  type OAuthOutcome,
} from "@/lib/connection-oauth";
import { fetchLoaded, type Loaded } from "@/lib/connection-load";

type Pending =
  "save" | "check" | "disconnect" | "oauth" | `options:${string}` | null;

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
  // 단추 연결을 마치고 돌아왔으면 막 연결한 것으로 보고 저절로 붙은 전문 에이전트를 알린다.
  const [justConnected, setJustConnected] = useState(
    oauthResult?.outcome === "CONNECTED",
  );
  // 마지막 등록이나 확인 응답의 저절로 붙이기 결과다. 단추 연결의 돌아오기는 응답에 없어 연결을 다시 읽은 바인딩으로 정한다.
  const [autoSpecialist, setAutoSpecialist] = useState<AutoSpecialist | null>(
    null,
  );
  const [noticeClosed, setNoticeClosed] = useState(false);
  // 새 등록·확인 결과나 해제가 오면 안내를 새로 그려 앞선 「다시 만들기」 결과나 만든 결과가 남지 않게 한다.
  // 준비된 연결을 그대로 두고 건너뛴 결과면 새로 그리지 않는다. 작성 중인 전문 에이전트 입력이 사라지지 않게 한다.
  const [noticeRound, setNoticeRound] = useState(0);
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
  const oauth = available ? (connector.oauth ?? null) : null;
  const auth = safeAuth(connection.auth);
  // 단추를 쓸 수 있으면 단추가 대신하는 칸을 「직접 입력」 아래 접는다.
  const folded = new Set(oauth?.ready ? oauth.fields : []);
  const title = connector?.title ?? id;
  const secretsFilled = fields
    .filter((field) => field.secret)
    .every((field) => values[field.key]?.trim());
  const complete = fields.every(
    (field) => !field.required || values[field.key]?.trim(),
  );
  const buttonFields = fields.filter((field) => !folded.has(field.key));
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
      return setError(started);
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
    if (busy || !complete) return;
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
    showConnected(result.data);
  }

  /** 새 연결 상태를 그린다. 저절로 붙인 결과를 맨 위 안내로 다시 연다. */
  function showConnected(next: ConnectorConnection) {
    if (next.status === "READY" && connection.status !== "READY") {
      setJustConnected(true);
    }
    setAutoSpecialist(next.autoSpecialist ?? null);
    setNoticeClosed(false);
    const unchanged =
      next.autoSpecialist?.status === "SKIPPED" &&
      connection.status === "READY" &&
      next.status === "READY";
    if (!unchanged) setNoticeRound((round) => round + 1);
    setLoaded({ kind: "ready", connector, connection: next });
  }

  async function refreshBindings() {
    const fresh = await readConnection(id);
    if (fresh.ok)
      setLoaded({ kind: "ready", connector, connection: fresh.data });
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
        result.code === "CONNECTOR_NOT_CONNECTED"
          ? "값을 다시 입력해 연결해 주세요."
          : result,
      );
    }
    setPending(null);
    if (!result.ok) return setError(result.message);
    if (kind === "check") showConnected(result.data);
    else {
      notices.setRevoke(result.data.oauthRevoke ?? null);
      setAutoSpecialist(null);
      setJustConnected(false);
      setNoticeRound((round) => round + 1);
      setLoaded({ kind: "ready", connector, connection: result.data });
    }
  }

  const status = connection.status;
  // 단추를 쓸 수 없는 플러그인의 입력 칸은 쓸 수 있게 연결된 뒤에만 「값 바꾸기」 로 접는다.
  const editFolded = status === "READY" && !auth.reconnectRequired;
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
      disabled={busy || !complete}
      loading={pending === "save"}
      loadingText="연결하는 중…"
    >
      {status === "DISCONNECTED" ? "연결하기" : "값 바꾸기"}
    </Button>
  );

  return (
    <PageFrame title={title} back={CONNECTION_BACK}>
      {noticeClosed ? null : (
        <ConnectorConnectedNotice
          key={noticeRound}
          connectorId={id}
          title={title}
          status={status}
          available={available}
          singleBinding={connector?.singleBinding === true}
          bindings={connection.bindings}
          autoSpecialist={autoSpecialist}
          justConnected={justConnected}
          startUseCase={connector?.startUseCase ?? null}
          needsShell={connector?.needsShell === true}
          onBindingsChanged={() => void refreshBindings()}
          onClose={() => {
            setNoticeClosed(true);
            setJustConnected(false);
            setAutoSpecialist(null);
          }}
        />
      )}
      <ScheduledTaskNotice tasks={connection.scheduledTasks} />
      <Card>
        <CardHeader>
          <ConnectorHeading connector={connector} title={title} />
        </CardHeader>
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
            canRetry={oauth?.ready === true}
            busy={busy || !canStart}
            onRetry={() => void connectWithOAuth()}
          />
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
              {folded.size > 0 ? buttonFields.map(renderField) : null}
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
              {folded.size > 0 ? (
                <details className="space-y-3" data-testid="manual-entry">
                  <summary className="cursor-pointer text-sm text-muted-foreground">
                    직접 입력
                  </summary>
                  {fields
                    .filter((field) => folded.has(field.key))
                    .map(renderField)}
                  {manualSubmit}
                </details>
              ) : (
                // 연결된 뒤에는 「값 바꾸기」 로 접고, 연결 전이나 다시 연결해야 하면 펼친다.
                // 같은 details 에 open 만 바꿔, 상태가 바뀌어도 입력 칸을 다시 만들지 않는다(rule-69).
                <details
                  className="space-y-3"
                  data-testid="connection-edit"
                  open={!editFolded || undefined}
                >
                  <summary
                    className={
                      editFolded
                        ? "cursor-pointer text-sm text-muted-foreground"
                        : "hidden"
                    }
                  >
                    값 바꾸기
                  </summary>
                  {fields.map(renderField)}
                  {manualSubmit}
                </details>
              )}
            </form>
          ) : null}
          {available && status !== "DISCONNECTED" ? (
            <Button
              disabled={busy}
              variant="outline"
              onClick={() => void act("check")}
              loading={pending === "check"}
              loadingText="확인하는 중…"
            >
              연결 다시 확인
            </Button>
          ) : null}
          <ConnectorToolsSection
            tools={connector?.tools ?? []}
            undeclaredTools={connection.undeclaredTools}
            standard={connector?.standardPlugin ? connection : undefined}
          />
          <ConnectorGrants connectorId={id} refreshKey={connection} />
          <ConnectorChanges connector={connector} title={title} />
          {status !== "DISCONNECTED" ? (
            <Button
              disabled={busy}
              variant="destructive"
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
