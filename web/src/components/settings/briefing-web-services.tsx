"use client";

import { Plus } from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";
import { cn } from "cn";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { describeFailure } from "@/components/error-message";
import {
  LengthHint,
  SaveRow,
  lengthOf,
  useInstructionDraft,
} from "@/components/settings/briefing-instruction";
import { SETTINGS_CARD } from "@/components/settings/settings-style";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import {
  addBriefingWebService,
  deleteBriefingWebService,
  updateBriefingWebService,
  type BriefingSetting,
  type BriefingWebService,
  type BriefingWebServiceRequest,
} from "@/lib/briefing";
import {
  fetchSavedLogins,
  type SavedLoginItem,
  type SavedLoginList,
} from "@/lib/saved-logins";

/** 읽을 것과 주소의 저장 한도다. 서버의 `BriefingItems` 한도와 같다(briefing-personalization 설계 DECISION12). */
export const BRIEFING_WEB_READ_MAX = 2_000;
export const BRIEFING_WEB_URL_MAX = 2_000;

const SAVE_FAILED =
  "웹 서비스를 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

/** 웹 서비스 API 의 까닭 코드마다 사용자가 할 일이다. 코드는 계약 `proactive/briefing.yaml` 의 웹 서비스 API 가 갖는다. */
export const WEB_SERVICE_FAILURES: Record<string, string> = {
  INTERNAL_ERROR: SAVE_FAILED,
  VALIDATION_FAILED: "읽을 것이나 주소가 너무 길어요. 줄여서 다시 해 주세요.",
  BRIEFING_WEB_READ_REQUIRED: "브리핑에서 읽을 것을 적어 주세요.",
  BRIEFING_WEB_NOT_HTTPS: "https:// 로 시작하는 주소를 적어 주세요.",
  BRIEFING_WEB_NOT_PUBLIC: "인터넷에서 열 수 있는 웹 주소를 적어 주세요.",
  BRIEFING_WEB_OWNED_SITE:
    "이 사이트는 외부 서비스 연결에서 연결해 브리핑에 넣어 주세요.",
  BRIEFING_WEB_SITE_MISMATCH:
    "주소가 고른 로그인의 사이트와 달라요. 같은 사이트의 주소를 적어 주세요.",
  SAVED_LOGIN_NOT_FOUND:
    "저장한 로그인을 찾지 못했어요. 화면을 다시 열어 주세요.",
  BRIEFING_ITEMS_UNREADABLE:
    "저장된 웹 서비스를 읽지 못해 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  BRIEFING_WEB_SERVICE_NOT_FOUND:
    "이미 지운 웹 서비스예요. 화면을 다시 열어 주세요.",
};

/** 줄 아래에 보일 주소의 호스트다. 읽지 못하는 주소는 그대로 보인다. */
function hostOf(url: string): string {
  try {
    return new URL(url).host;
  } catch {
    return url;
  }
}

/**
 * 웹 서비스 목록의 상태다. 켜고 끄기는 줄마다 낙관적으로 바꾸고, 더하기와 지우기의 응답이 오는 사이 아직 저장 중인 스위치 값은
 * 응답으로 덮지 않는다(rule-61).
 */
export function useBriefingWebServices(
  initial: BriefingSetting["webServices"],
) {
  const [services, setServices] = useState(initial);
  const [toggling, setToggling] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const pending = useRef(new Map<string, boolean>());
  // 목록 전체를 바꾸는 요청(더하기, 지우기)의 순번이다. 먼저 시작한 요청의 응답이 늦게 와도 뒤 요청의 목록을 덮지 않는다.
  const issued = useRef(0);
  const applied = useRef(0);
  // 저장을 마친 스위치 값과 그때의 순번이다. 그보다 먼저 시작한 목록 요청의 응답은 이 값을 되돌리지 못한다(rule-68).
  const settled = useRef(new Map<string, { enabled: boolean; seq: number }>());

  function patchRow(id: string, change: Partial<BriefingWebService>) {
    setServices(
      (current) =>
        current?.map((row) => (row.id === id ? { ...row, ...change } : row)) ??
        null,
    );
  }

  /** 목록 전체를 바꾸는 요청을 시작할 때 순번을 받는다. 응답은 그 순번과 함께 `replaceAll` 에 넘긴다. */
  function begin(): number {
    issued.current += 1;
    return issued.current;
  }

  function replaceAll(next: BriefingSetting, seq: number) {
    if (seq < applied.current) return;
    applied.current = seq;
    setServices(
      next.webServices?.map((row) => {
        const enabled = pending.current.get(row.id);
        if (enabled !== undefined) return { ...row, enabled };
        const done = settled.current.get(row.id);
        return done !== undefined && done.seq >= seq
          ? { ...row, enabled: done.enabled }
          : row;
      }) ?? null,
    );
  }

  async function toggle(service: BriefingWebService, enabled: boolean) {
    const { id } = service;
    pending.current.set(id, enabled);
    setToggling((current) => [...current, id]);
    setError(null);
    patchRow(id, { enabled });
    try {
      const response = await updateBriefingWebService(id, { enabled });
      if (!response.ok) {
        throw new Error(await describeFailure(response, WEB_SERVICE_FAILURES));
      }
      const next = (await response.json()) as BriefingSetting;
      const saved = next.webServices?.find((row) => row.id === id);
      pending.current.delete(id);
      settled.current.set(id, {
        enabled: saved?.enabled ?? enabled,
        seq: issued.current,
      });
      patchRow(id, { enabled: saved?.enabled ?? enabled });
    } catch (caught) {
      pending.current.delete(id);
      patchRow(id, { enabled: service.enabled });
      setError(caught instanceof Error ? caught.message : SAVE_FAILED);
    } finally {
      setToggling((current) => current.filter((value) => value !== id));
    }
  }

  async function remove(id: string): Promise<boolean> {
    setError(null);
    const seq = begin();
    try {
      const response = await deleteBriefingWebService(id);
      if (!response.ok) {
        if ((await codeOf(response)) === "BRIEFING_WEB_SERVICE_NOT_FOUND") {
          // 다른 화면에서 이미 지웠다. 지우려던 결과와 같으니 그 줄만 뺀다.
          setServices(
            (current) => current?.filter((row) => row.id !== id) ?? null,
          );
          return true;
        }
        setError(await describeFailure(response, WEB_SERVICE_FAILURES));
        return false;
      }
      replaceAll((await response.json()) as BriefingSetting, seq);
      return true;
    } catch {
      setError(SAVE_FAILED);
      return false;
    }
  }

  return {
    services,
    toggling,
    error,
    toggle,
    remove,
    begin,
    replaceAll,
    patchRow,
  };
}

/** 실패 응답의 까닭 코드다. 본문은 뒤에서 문구로 다시 읽으므로 복사본을 읽는다. */
async function codeOf(response: Response): Promise<string | null> {
  try {
    const payload = (await response.clone().json()) as { code?: unknown };
    return typeof payload.code === "string" ? payload.code : null;
  } catch {
    return null;
  }
}

/**
 * 「브리핑에 넣을 서비스」 목록의 웹 서비스 줄이다(briefing-personalization 스펙 REQ5, REQ7). 「웹」 표시와 스위치, 읽을 것 칸,
 * 지우기를 갖고, 마지막 읽기에서 로그인이 풀렸으면 「로그인 필요」 를 보인다.
 */
export function BriefingWebServiceRow({
  service,
  toggling,
  onToggle,
  onSaved,
  onDelete,
}: {
  service: BriefingWebService;
  toggling: boolean;
  onToggle: (enabled: boolean) => void;
  onSaved: (saved: BriefingWebService) => void;
  onDelete: () => void;
}) {
  const id = useId();
  const readId = `${id}-read`;
  const field = useInstructionDraft(
    service.read,
    BRIEFING_WEB_READ_MAX,
    (text) => updateBriefingWebService(service.id, { read: text }),
    (setting) => {
      const saved = setting.webServices?.find((row) => row.id === service.id);
      if (saved) onSaved(saved);
      return saved?.read;
    },
    { failures: WEB_SERVICE_FAILURES, required: true },
  );
  return (
    <li className="space-y-2">
      <div className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-1.5">
            <Label htmlFor={id}>{service.name}</Label>
            <Badge variant="outline">웹</Badge>
            {service.loginRequired ? (
              <Badge variant="warning">로그인 필요</Badge>
            ) : null}
          </div>
          <p className="text-sm break-all text-muted-foreground">
            {hostOf(service.url)}
          </p>
          {service.loginRequired ? (
            <p className="text-sm text-muted-foreground">
              지난 브리핑에서 로그인이 풀려 읽지 못했어요. 브리핑 답의 이어 하기
              단추를 누르면 대화에서 로그인할 수 있어요.
            </p>
          ) : null}
        </div>
        <Switch
          id={id}
          checked={service.enabled}
          disabled={toggling}
          onCheckedChange={onToggle}
        />
      </div>
      <Label htmlFor={readId} className="text-sm">
        <span className="sr-only">{service.name} </span>읽을 것
      </Label>
      <Textarea
        id={readId}
        value={field.draft}
        onChange={(event) => field.edit(event.target.value)}
      />
      <LengthHint text={field.draft} max={BRIEFING_WEB_READ_MAX} />
      {field.draft.trim() === "" ? (
        <p className="text-sm text-muted-foreground">
          브리핑에서 읽을 것을 적어 주세요.
        </p>
      ) : null}
      <SaveRow
        state={field.state}
        blocked={field.blocked}
        onSave={() => void field.save()}
        label="읽을 것 저장"
      >
        <Button
          type="button"
          size="sm"
          variant="ghost"
          aria-label={`${service.name} 지우기`}
          onClick={onDelete}
        >
          지우기
        </Button>
      </SaveRow>
    </li>
  );
}

/** 웹 서비스 지우기의 확인 창이다. 저장한 로그인은 지우지 않는다(스펙 DECISION12). */
export function DeleteWebServiceDialog({
  service,
  busy,
  onCancel,
  onConfirm,
}: {
  service: BriefingWebService;
  busy: boolean;
  onCancel: () => void;
  onConfirm: () => void;
}) {
  return (
    <DeleteBrowserDialog
      title={`${service.name} 웹 서비스를 지울까요?`}
      description="브리핑이 더 읽지 않고, 적어 둔 읽을 것도 함께 지워요. 저장한 로그인은 그대로 남아요."
      busy={busy}
      onCancel={onCancel}
      onConfirm={onConfirm}
    />
  );
}

/** 웹 서비스를 더할 때 고를 수 있는 저장한 로그인이다. */
function useLoginChoices(): SavedLoginItem[] | null {
  const [logins, setLogins] = useState<SavedLoginItem[] | null>(null);
  useEffect(() => {
    let cancelled = false;
    fetchSavedLogins()
      .then(async (response) =>
        response.ok ? ((await response.json()) as SavedLoginList) : null,
      )
      .then((list) => {
        if (cancelled) return;
        setLogins(list?.available ? [...list.items] : []);
      })
      .catch(() => {
        // 목록을 읽지 못해도 주소로는 더할 수 있다.
        if (!cancelled) setLogins([]);
      });
    return () => {
      cancelled = true;
    };
  }, []);
  return logins;
}

/** 주소로 더하기를 고른 선택 칸의 값이다. 사이트 이름과 겹치지 않는다. */
const BY_ADDRESS = "";

/**
 * 「웹 서비스 더하기」 다(스펙 REQ5). 저장한 로그인을 고르거나 주소를 적고, 무엇을 읽을지를 쓴다. 읽을 것이 비면 더하지 않는다.
 */
export function AddBriefingWebService({
  begin,
  onAdded,
}: {
  begin: () => number;
  onAdded: (next: BriefingSetting, seq: number) => void;
}) {
  const [open, setOpen] = useState(false);
  if (!open) {
    return (
      <Button
        type="button"
        variant="outline"
        size="sm"
        onClick={() => setOpen(true)}
      >
        <Plus aria-hidden="true" />웹 서비스 더하기
      </Button>
    );
  }
  return (
    <AddWebServiceForm
      begin={begin}
      onAdded={(next, seq) => {
        onAdded(next, seq);
        setOpen(false);
      }}
      onCancel={() => setOpen(false)}
    />
  );
}

function AddWebServiceForm({
  begin,
  onAdded,
  onCancel,
}: {
  begin: () => number;
  onAdded: (next: BriefingSetting, seq: number) => void;
  onCancel: () => void;
}) {
  const id = useId();
  const logins = useLoginChoices();
  const [site, setSite] = useState<string | null>(null);
  const [url, setUrl] = useState("");
  const [read, setRead] = useState("");
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // 처음 고른 값은 저장한 로그인의 첫 줄이다. 없으면 주소로 더한다.
  const chosen = site ?? logins?.[0]?.site ?? BY_ADDRESS;
  const byAddress = chosen === BY_ADDRESS;
  const blocked =
    adding ||
    logins === null ||
    read.trim() === "" ||
    lengthOf(read) > BRIEFING_WEB_READ_MAX ||
    url.trim().length > BRIEFING_WEB_URL_MAX ||
    (byAddress && url.trim() === "");

  async function add() {
    if (blocked) return;
    const body: BriefingWebServiceRequest = byAddress
      ? { url: url.trim(), read }
      : { site: chosen, url: url.trim() || null, read };
    setAdding(true);
    setError(null);
    const seq = begin();
    try {
      const response = await addBriefingWebService(body);
      if (!response.ok) {
        setError(await describeFailure(response, WEB_SERVICE_FAILURES));
        return;
      }
      onAdded((await response.json()) as BriefingSetting, seq);
    } catch {
      setError(SAVE_FAILED);
    } finally {
      setAdding(false);
    }
  }

  return (
    <div className={cn("space-y-3", SETTINGS_CARD)}>
      <h3 className="font-semibold">웹 서비스 더하기</h3>
      {logins === null ? (
        <p className="text-sm text-muted-foreground">
          저장한 로그인을 불러오는 중이에요.
        </p>
      ) : logins.length > 0 ? (
        <div className="flex flex-col gap-1.5">
          <Label htmlFor={`${id}-site`}>저장한 로그인에서 고르기</Label>
          <NativeSelect
            id={`${id}-site`}
            value={chosen}
            onChange={(event) => setSite(event.target.value)}
          >
            {logins.map((login) => (
              <option key={login.site} value={login.site}>
                {login.siteName} ({login.site})
              </option>
            ))}
            <option value={BY_ADDRESS}>주소 적기</option>
          </NativeSelect>
        </div>
      ) : null}
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={`${id}-url`}>
          {byAddress ? "주소" : "바로 열 주소(비우면 첫 화면)"}
        </Label>
        <Input
          id={`${id}-url`}
          inputMode="url"
          autoComplete="off"
          placeholder="https://"
          // 저장한 로그인 목록이 오기 전에 적은 주소는 목록이 온 뒤 "바로 열 주소" 로 뜻이 바뀐다. 오기 전에는 막는다.
          disabled={logins === null}
          value={url}
          onChange={(event) => setUrl(event.target.value)}
        />
        {url.trim().length > BRIEFING_WEB_URL_MAX ? (
          <p role="alert" className="text-sm text-destructive">
            주소는 {BRIEFING_WEB_URL_MAX.toLocaleString("ko-KR")}자까지 적을 수
            있어요.
          </p>
        ) : null}
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={`${id}-read`}>브리핑에서 읽을 것</Label>
        <Textarea
          id={`${id}-read`}
          value={read}
          placeholder="예: 가족 캘린더의 오늘과 내일 일정"
          onChange={(event) => setRead(event.target.value)}
        />
        <LengthHint text={read} max={BRIEFING_WEB_READ_MAX} />
      </div>
      {logins !== null && logins.length === 0 ? (
        <p className="text-sm text-muted-foreground">
          저장한 로그인이 없으면 주소를 적어요. 로그인이 필요하면 브리핑이 알려
          드리고, 대화에서 한 번 로그인하면 돼요.
        </p>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      <div className="flex items-center gap-2">
        <Button
          type="button"
          size="sm"
          disabled={blocked}
          loading={adding}
          loadingText="더하는 중"
          onClick={() => void add()}
        >
          더하기
        </Button>
        <Button
          type="button"
          size="sm"
          variant="ghost"
          // 더하는 중에 닫고 다시 열면 앞 요청의 완료가 새로 연 칸을 닫는다. 끝날 때까지 막는다(rule-61).
          disabled={adding}
          onClick={onCancel}
        >
          취소
        </Button>
      </div>
    </div>
  );
}
