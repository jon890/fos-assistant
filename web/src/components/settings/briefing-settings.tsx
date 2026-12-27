"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { describeError } from "@/components/error-message";
import { briefingQuietNote } from "@/components/notification/quiet-hours";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import {
  BriefingConnectorInstruction,
  BriefingInstructionSection,
} from "@/components/settings/briefing-instruction";
import {
  AddBriefingWebService,
  BriefingWebServiceRow,
  DeleteWebServiceDialog,
  useBriefingWebServices,
} from "@/components/settings/briefing-web-services";
import { Switch } from "@/components/ui/switch";
import { formatWhen } from "@/lib/format";
import { runNowText, type RunNowResult } from "@/lib/task";
import {
  fetchBriefing,
  runBriefingNow,
  saveBriefing,
  saveBriefingConnector,
  type BriefingConnector,
  type BriefingSetting,
  type BriefingWebService,
} from "@/lib/briefing";
import {
  fetchPushSettings,
  type PushSettingsData,
  type QuietHours,
} from "@/lib/push";

type ErrorPayload = { code?: string; message?: string };

async function errorOf(response: Response, fallback: string): Promise<string> {
  const payload = (await response.json().catch(() => ({}))) as ErrorPayload;
  return describeError(
    payload.code ?? "INTERNAL_ERROR",
    payload.message ?? fallback,
  );
}

/** 저장된 조용한 시간이다. 안내 문장에만 쓰므로 읽지 못하면 null 로 두고 브리핑 설정은 그대로 보인다. */
async function readQuietHours(): Promise<QuietHours | null> {
  try {
    const response = await fetchPushSettings();
    if (!response.ok) return null;
    return ((await response.json()) as PushSettingsData).quietHours;
  } catch {
    return null;
  }
}

/**
 * 설정의 「아침 브리핑」 이다(docs/features/chat/single-chat-ui/spec.md 의 REQ11). 켜짐과 시각을 읽고 저장한다. 서비스 시간대를 따른다.
 * 전체 지침과 서비스마다의 지침은 docs/features/proactive/briefing-personalization/spec.md 의 REQ1, REQ2 이고, 웹 서비스 줄은 REQ5, REQ7 이다.
 */
export function BriefingSettings() {
  const [setting, setSetting] = useState<BriefingSetting | null>(null);
  const [enabled, setEnabled] = useState(true);
  const [time, setTime] = useState("07:00");
  const [quietNote, setQuietNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [justSaved, setJustSaved] = useState(false);
  // 방금 저장했고 그 뒤로 바꾼 것이 없을 때만 참이다.
  const saved =
    justSaved && setting?.enabled === enabled && setting.time === time;

  useEffect(() => {
    let cancelled = false;
    const briefing = fetchBriefing().then(async (response) => {
      if (!response.ok) {
        throw new Error(await errorOf(response, "설정을 읽지 못했어요."));
      }
      return response.json() as Promise<BriefingSetting>;
    });
    // 안내 문장이 늦게 끼어들어 저장 단추가 밀리지 않게 둘을 함께 기다린다.
    Promise.all([briefing, readQuietHours()])
      .then(([loaded, quiet]) => {
        if (cancelled) return;
        setQuietNote(briefingQuietNote(quiet));
        setSetting(loaded);
        setEnabled(loaded.enabled);
        setTime(loaded.time);
      })
      .catch((caught: unknown) => {
        if (cancelled) return;
        setError(
          caught instanceof Error
            ? caught.message
            : "설정을 읽지 못했어요. 잠시 뒤 다시 열어 주세요.",
        );
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (setting === null || saving) return;
    setSaving(true);
    setError(null);
    setJustSaved(false);
    try {
      const response = await saveBriefing({ enabled, time });
      if (!response.ok) {
        setError(
          await errorOf(response, "아침 브리핑 설정을 저장하지 못했어요."),
        );
        return;
      }
      const next = (await response.json()) as BriefingSetting;
      setSetting((current) =>
        current === null
          ? current
          : { ...next, connectors: current.connectors },
      );
      // 저장하는 사이 바꾼 칸을 덮지 않게 고른 값은 그대로 둔다(rule-61).
      setJustSaved(true);
    } catch {
      setError(
        "아침 브리핑 설정을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      );
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="w-full">
      <h1 className="text-xl font-semibold">아침 브리핑</h1>
      <p className="mt-1 mb-4 text-sm text-muted-foreground">
        매일 정한 시각에 연결한 서비스를 보고 아침에 챙길 것을 대화에 남겨요.
        챙길 것이 없는 날은 남기지 않아요.
      </p>
      {error ? (
        <Notice variant="error" role="alert" className="mb-3">
          {error}
        </Notice>
      ) : null}
      {setting === null ? (
        error ? null : (
          <p className="text-sm text-muted-foreground">
            아침 브리핑 설정을 불러오는 중이에요.
          </p>
        )
      ) : (
        <form
          onSubmit={(event) => void save(event)}
          className="flex flex-col gap-4"
        >
          <div className="flex items-center justify-between gap-4">
            <Label htmlFor="briefing-enabled">아침 브리핑 받기</Label>
            <Switch
              id="briefing-enabled"
              aria-label="아침 브리핑 받기"
              checked={enabled}
              onCheckedChange={setEnabled}
            />
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="briefing-time">시각(한국 시간)</Label>
            <Input
              id="briefing-time"
              type="time"
              required
              value={time}
              onChange={(event) => setTime(event.target.value)}
              className="w-40"
            />
          </div>
          {quietNote ? (
            <p className="text-sm text-muted-foreground">{quietNote}</p>
          ) : null}
          {setting.enabled && setting.nextFireAt ? (
            <p className="text-sm text-muted-foreground">
              다음 브리핑: {formatWhen(setting.nextFireAt)}
            </p>
          ) : null}
          <div className="flex items-center gap-3">
            <Button type="submit" disabled={saving}>
              {saving ? "저장하는 중" : "저장"}
            </Button>
            {saved ? (
              <span role="status" className="text-sm text-muted-foreground">
                저장했어요
              </span>
            ) : null}
          </div>
        </form>
      )}
      {setting !== null ? <BriefingRunNow enabled={setting.enabled} /> : null}
      {setting !== null ? (
        <BriefingInstructionSection initial={setting.instruction} />
      ) : null}
      {setting !== null ? (
        <BriefingConnectorSettings
          initialConnectors={setting.connectors ?? null}
          initialWebServices={setting.webServices ?? null}
        />
      ) : null}
    </div>
  );
}

/** 저장된 브리핑을 지금 한 번 돌린다. `enabled` 는 입력 중인 값이 아니라 저장된 켜짐이다. */
function BriefingRunNow({ enabled }: { enabled: boolean }) {
  const [starting, setStarting] = useState(false);
  const [result, setResult] = useState<RunNowResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function runNow() {
    setStarting(true);
    setError(null);
    setResult(null);
    try {
      const response = await runBriefingNow();
      if (!response.ok) {
        setError(await errorOf(response, "브리핑을 실행하지 못했어요."));
        return;
      }
      setResult((await response.json()) as RunNowResult);
    } catch {
      setError("브리핑을 실행하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setStarting(false);
    }
  }

  return (
    <div className="mt-4 space-y-2">
      <Button
        variant="outline"
        disabled={!enabled}
        loading={starting}
        loadingText="시작하는 중"
        onClick={() => void runNow()}
      >
        지금 실행
      </Button>
      {enabled ? null : (
        <p className="text-sm text-muted-foreground">
          아침 브리핑을 켜고 저장하면 지금 실행할 수 있어요.
        </p>
      )}
      {enabled && result ? (
        <Notice
          variant={result.outcome === "SKIPPED" ? "warning" : "info"}
          role="status"
        >
          {runNowText(result)}
        </Notice>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
    </div>
  );
}

function BriefingConnectorSettings({
  initialConnectors,
  initialWebServices,
}: {
  initialConnectors: BriefingSetting["connectors"];
  initialWebServices: BriefingSetting["webServices"];
}) {
  const [connectors, setConnectors] = useState(initialConnectors);
  const web = useBriefingWebServices(initialWebServices);
  const [savingConnectors, setSavingConnectors] = useState<string[]>([]);
  const [connectorError, setConnectorError] = useState<string | null>(null);

  function setConnectorEnabled(connectorId: string, enabled: boolean) {
    setConnectors(
      (current) =>
        current?.map((row) =>
          row.connectorId === connectorId ? { ...row, enabled } : row,
        ) ?? null,
    );
  }

  async function toggleConnector(
    connector: BriefingConnector,
    enabled: boolean,
  ) {
    const { connectorId } = connector;
    setSavingConnectors((current) => [...current, connectorId]);
    setConnectorError(null);
    setConnectorEnabled(connectorId, enabled);
    try {
      const response = await saveBriefingConnector(connectorId, enabled);
      if (!response.ok) {
        throw new Error(
          await errorOf(response, "서비스 설정을 저장하지 못했어요."),
        );
      }
      const next = (await response.json()) as BriefingSetting;
      const saved = next.connectors?.find(
        (row) => row.connectorId === connectorId,
      );
      setConnectorEnabled(connectorId, saved?.enabled ?? enabled);
    } catch (caught) {
      setConnectorEnabled(connectorId, connector.enabled);
      setConnectorError(
        caught instanceof Error
          ? caught.message
          : "서비스 설정을 저장하지 못했어요.",
      );
    } finally {
      setSavingConnectors((current) =>
        current.filter((id) => id !== connectorId),
      );
    }
  }

  const noConnectors = connectors !== null && connectors.length === 0;
  const noWeb = web.services === null || web.services.length === 0;
  return (
    <section className="mt-6 space-y-3">
      <h2 className="font-semibold">브리핑에 넣을 서비스</h2>
      {connectorError ? (
        <Notice variant="error" role="alert">
          {connectorError}
        </Notice>
      ) : null}
      {web.error ? (
        <Notice variant="error" role="alert">
          {web.error}
        </Notice>
      ) : null}
      {connectors === null ? (
        <p className="text-sm text-muted-foreground">
          서비스 목록을 읽지 못했어요
        </p>
      ) : noConnectors && noWeb ? (
        <p className="text-sm text-muted-foreground">
          연결한 서비스가 없어요.{" "}
          <Link className="underline" href="/connections">
            외부 서비스 연결
          </Link>
        </p>
      ) : null}
      <ul className="space-y-3">
        {connectors?.map((connector) => (
          <BriefingConnectorRow
            key={connector.connectorId}
            connector={connector}
            saving={savingConnectors.includes(connector.connectorId)}
            onToggle={(checked) => void toggleConnector(connector, checked)}
          />
        ))}
        <BriefingWebServiceRows web={web} />
      </ul>
      {web.services === null ? (
        <p className="text-sm text-muted-foreground">
          웹 서비스 목록을 읽지 못했어요
        </p>
      ) : (
        <AddBriefingWebService begin={web.begin} onAdded={web.replaceAll} />
      )}
    </section>
  );
}

function BriefingConnectorRow({
  connector,
  saving,
  onToggle,
}: {
  connector: BriefingConnector;
  saving: boolean;
  onToggle: (checked: boolean) => void;
}) {
  const id = `briefing-connector-${connector.connectorId}`;
  return (
    <li className="space-y-1">
      <div className="flex items-center justify-between gap-4">
        <div>
          <Label htmlFor={id}>{connector.title}</Label>
          {connector.lineSummary ? (
            <p className="text-sm text-muted-foreground">
              {connector.lineSummary}
            </p>
          ) : null}
          {connector.reconnectRequired ? (
            <p className="text-sm text-muted-foreground">
              권한이 만료돼 읽지 못하고 있어요
            </p>
          ) : null}
        </div>
        <Switch
          id={id}
          checked={connector.enabled}
          disabled={saving}
          onCheckedChange={onToggle}
        />
      </div>
      <BriefingConnectorInstruction
        connectorId={connector.connectorId}
        title={connector.title}
        instruction={connector.instruction}
      />
    </li>
  );
}

/** 플러그인 줄 뒤에 같은 목록으로 이어지는 웹 서비스 줄이다(스펙 DECISION2). */
function BriefingWebServiceRows({
  web,
}: {
  web: ReturnType<typeof useBriefingWebServices>;
}) {
  const [deleting, setDeleting] = useState<BriefingWebService | null>(null);
  const [busy, setBusy] = useState(false);
  return (
    <>
      {web.services?.map((service) => (
        <BriefingWebServiceRow
          key={service.id}
          service={service}
          toggling={web.toggling.includes(service.id)}
          onToggle={(checked) => void web.toggle(service, checked)}
          onSaved={(saved) =>
            web.patchRow(service.id, {
              read: saved.read,
              loginRequired: saved.loginRequired,
            })
          }
          onDelete={() => setDeleting(service)}
        />
      ))}
      {deleting ? (
        <DeleteWebServiceDialog
          service={deleting}
          busy={busy}
          onCancel={() => setDeleting(null)}
          onConfirm={() => {
            setBusy(true);
            void web.remove(deleting.id).finally(() => {
              setBusy(false);
              setDeleting(null);
            });
          }}
        />
      ) : null}
    </>
  );
}
