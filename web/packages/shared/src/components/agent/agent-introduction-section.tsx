"use client";

import { useId, useState } from "react";
import { cn } from "cn";
import { Button } from "../ui/button.tsx";
import { Input } from "../ui/input.tsx";
import { Notice } from "../ui/notice.tsx";
import { describeError } from "../error-message.ts";
import { saveAgentIntroduction } from "../../lib/agent-api.ts";
import {
  AGENT_COLORS,
  AGENT_DESCRIPTION_MAX_CHARS,
  AGENT_ICONS,
  AGENT_NAME_MAX_CHARS,
  asAgentColor,
  badgeColorClass,
  capabilitiesLine,
  type AgentColor,
} from "../../lib/agent-badge.ts";
import { PRIMARY_AGENT_NAME, type AgentCapabilities } from "../../lib/agent.ts";
import { AgentAvatar } from "./agent-avatar";

/** 상세 「소개」 절이 처음 받는 값이다. 일반 목록이나 관리자 목록의 줄에서 온다. */
export type AgentIntroductionValue = {
  name: string;
  description?: string | null;
  icon?: string | null;
  color?: string | null;
  capabilities?: AgentCapabilities;
};

/** 색 고르기 단추에 붙이는 읽기 이름이다 */
const COLOR_LABELS: Record<AgentColor, string> = {
  VIOLET: "보라",
  BLUE: "파랑",
  TEAL: "청록",
  GREEN: "초록",
  AMBER: "노랑",
  ORANGE: "주황",
  ROSE: "분홍",
  SLATE: "회색",
};

type ErrorPayload = { code: string; message: string };

/**
 * 에이전트의 이름, 한 줄 소개, 아이콘, 색을 고치는 절이다(docs/features/agent/agent-team/flow.md 「소개와 할 수 있는 일」).
 * 고칠 수 없는 사람에게는 읽기만 보인다. 할 수 있는 일은 붙인 서비스와 스킬에서 모으므로 여기서 고치지 않는다.
 * 기본 비서는 이름을 비워 저장할 수 있고, 서버가 기본 이름 "비서" 로 되돌린다(docs/features/chat/agent-avatar/spec.md 의 REQ1).
 * 비서는 어디서나 고른 아바타 팩의 본래 색이라 이모지와 색 고르기를 그리지 않는다. 이미 저장된 값은 지우지 않고 저장할 때 그대로 다시 보낸다
 * (docs/features/chat/assistant-presence/spec.md 의 DECISION14).
 */
export function AgentIntroductionSection({
  code,
  initial,
  editable,
  primary = false,
  assistant = primary,
  onSaved,
}: {
  code: string;
  initial: AgentIntroductionValue;
  editable: boolean;
  /** 요청자의 기본 비서다. 이름 칸을 비워 저장할 수 있다 */
  primary?: boolean;
  /** 비서 모습으로 그린다. 요청자의 기본 비서이거나 관리자가 연 다른 사용자의 비서다. 주지 않으면 `primary` 를 따른다 */
  assistant?: boolean;
  onSaved?(name: string): void;
}) {
  const [name, setName] = useState(initial.name);
  const [description, setDescription] = useState(initial.description ?? "");
  const [icon, setIcon] = useState<string | null>(initial.icon ?? null);
  const [color, setColor] = useState<AgentColor | null>(
    asAgentColor(initial.color),
  );
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const trimmedName = name.trim();
  const descriptionLength = description.trim().length;
  const invalid =
    (trimmedName.length === 0 && !primary) ||
    trimmedName.length > AGENT_NAME_MAX_CHARS ||
    descriptionLength > AGENT_DESCRIPTION_MAX_CHARS;
  const capabilities = capabilitiesLine(initial.capabilities);

  function touched() {
    setSaved(false);
    setError(null);
  }

  async function save() {
    setSaving(true);
    setError(null);
    try {
      const response = await saveAgentIntroduction(code, {
        name: trimmedName,
        description: description.trim() || null,
        icon,
        color,
      });
      if (!response.ok) {
        const failure = (await response.json()) as ErrorPayload;
        setError(describeError(failure.code, failure.message));
        return;
      }
      // 빈 이름은 서버가 기본 이름으로 바꿔 저장하므로 응답의 이름을 칸과 제목에 쓴다.
      // 저장하는 동안 칸을 다시 고쳤으면 새 입력을 지우지 않는다(rule-61).
      const savedName =
        ((await response.json()) as { name?: string }).name ?? trimmedName;
      setName((current) =>
        current.trim() === trimmedName ? savedName : current,
      );
      setSaved(true);
      onSaved?.(savedName);
    } catch {
      setError(describeError("INTERNAL_ERROR", "저장하지 못했어요."));
    } finally {
      setSaving(false);
    }
  }

  const fallbackName = primary ? PRIMARY_AGENT_NAME : initial.name;
  const preview = { name: trimmedName || fallbackName, code, icon, color };

  return (
    <section
      aria-label="소개"
      className="mt-8 rounded-md border border-border p-4"
    >
      <h2 className="font-semibold">소개</h2>
      <p className="mt-1 text-sm text-muted-foreground">
        대화의 답과 에이전트 목록에 보이는 이름표예요. 다른 에이전트가 일을 맡길
        때도 이 소개를 봐요.
      </p>
      <div className="mt-4 flex items-center gap-3">
        <AgentAvatar
          agent={preview}
          primary={assistant}
          mood="idle"
          motion="still"
          className="size-8"
        />
        <div className="min-w-0">
          <p className="truncate text-sm font-medium">{preview.name}</p>
          <p className="truncate text-xs text-muted-foreground">
            {description.trim() || capabilities}
          </p>
        </div>
      </div>
      {capabilities ? (
        <p className="mt-3 text-sm">
          <span className="text-muted-foreground">할 수 있는 일 </span>
          {capabilities}
        </p>
      ) : null}
      {editable ? (
        <div className="mt-4 grid gap-4">
          <NameField
            value={name}
            primary={primary}
            onChange={(value) => {
              setName(value);
              touched();
            }}
          />
          <label className="grid gap-1 text-sm">
            한 줄 소개
            <Input
              value={description}
              placeholder="예: 쇼핑 검색과 장바구니를 맡아요"
              onChange={(event) => {
                setDescription(event.target.value);
                touched();
              }}
            />
            <span className="text-xs text-muted-foreground">
              {descriptionLength <= AGENT_DESCRIPTION_MAX_CHARS
                ? `${AGENT_DESCRIPTION_MAX_CHARS - descriptionLength}자 더 쓸 수 있어요`
                : `${descriptionLength - AGENT_DESCRIPTION_MAX_CHARS}자 넘게 썼어요`}
            </span>
          </label>
          {assistant ? null : (
            <IntroductionPickers
              name={preview.name}
              code={code}
              icon={icon}
              color={color}
              onIcon={(value) => {
                setIcon(value);
                touched();
              }}
              onColor={(value) => {
                setColor(value);
                touched();
              }}
            />
          )}
          {error ? (
            <Notice variant="error" role="alert" className="break-all">
              {error}
            </Notice>
          ) : null}
          {saved ? <p className="text-sm">저장했어요.</p> : null}
          <div>
            <Button
              onClick={() => void save()}
              disabled={invalid}
              loading={saving}
              loadingText="저장 중"
            >
              소개 저장
            </Button>
          </div>
        </div>
      ) : null}
    </section>
  );
}

/**
 * 이름 칸이다. 기본 비서면 비워 저장할 수 있다는 안내를 칸 아래에 둔다.
 * 안내를 label 밖에 두어 이름 칸의 읽기 이름이 "이름" 하나로 남게 한다.
 */
function NameField({
  value,
  primary,
  onChange,
}: {
  value: string;
  primary: boolean;
  onChange(value: string): void;
}) {
  const hintId = useId();
  return (
    <>
      <label className="grid gap-1 text-sm">
        이름
        <Input
          value={value}
          maxLength={AGENT_NAME_MAX_CHARS}
          aria-describedby={primary ? hintId : undefined}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        />
      </label>
      {primary ? (
        <p id={hintId} className="-mt-3 text-xs text-muted-foreground">
          {`비워 두고 저장하면 이름이 "${PRIMARY_AGENT_NAME}" 로 돌아가요`}
        </p>
      ) : null}
    </>
  );
}

/**
 * 아이콘과 색 고르기다. 아이콘을 고르지 않으면 배지 없는 색 캐릭터, 색을 고르지 않으면 자동 색으로 그린다.
 * 첫 칸 "이모지 없음" 은 지금 고르는 중인 색의 배지 없는 캐릭터라 색을 바꾸면 저장 전에도 바로 바뀐다
 * (docs/features/chat/assistant-presence/spec.md 의 DECISION20).
 */
export function IntroductionPickers({
  name,
  code,
  icon,
  color,
  onIcon,
  onColor,
}: {
  /** 지금 고치는 중인 이름이다. 첫 칸이 위 미리보기와 같은 모습이 된다 */
  name: string;
  code: string;
  icon: string | null;
  color: AgentColor | null;
  onIcon(value: string | null): void;
  onColor(value: AgentColor | null): void;
}) {
  return (
    <>
      <fieldset>
        <legend className="text-sm">아이콘</legend>
        <div
          role="group"
          aria-label="아이콘"
          className="mt-1 flex flex-wrap gap-2"
        >
          <Choice
            label="이모지 없음"
            checked={icon === null}
            onSelect={() => {
              onIcon(null);
            }}
          >
            <AgentAvatar
              agent={{ name, code, icon: null, color }}
              primary={false}
              mood="idle"
              motion="still"
              className="size-5"
            />
          </Choice>
          {AGENT_ICONS.map((value) => (
            <Choice
              key={value}
              label={value}
              checked={icon === value}
              onSelect={() => {
                onIcon(value);
              }}
            >
              {value}
            </Choice>
          ))}
        </div>
      </fieldset>
      <fieldset>
        <legend className="text-sm">색</legend>
        <div role="group" aria-label="색" className="mt-1 flex flex-wrap gap-2">
          <Choice
            label="자동"
            checked={color === null}
            onSelect={() => {
              onColor(null);
            }}
          >
            <span
              className={cn("size-5 rounded-full", badgeColorClass(null, code))}
            />
          </Choice>
          {AGENT_COLORS.map((value) => (
            <Choice
              key={value}
              label={COLOR_LABELS[value]}
              checked={color === value}
              onSelect={() => {
                onColor(value);
              }}
            >
              <span
                className={cn(
                  "size-5 rounded-full",
                  badgeColorClass(value, code),
                )}
              />
            </Choice>
          ))}
        </div>
      </fieldset>
    </>
  );
}

/** 아이콘과 색 고르기의 단추 하나다. 고른 것은 테두리로 보인다 */
function Choice({
  label,
  checked,
  onSelect,
  children,
}: {
  label: string;
  checked: boolean;
  onSelect(): void;
  children: React.ReactNode;
}) {
  return (
    <button
      type="button"
      aria-pressed={checked}
      aria-label={label}
      onClick={onSelect}
      className={cn(
        "touch-area flex size-9 items-center justify-center rounded-md border text-base",
        checked
          ? "border-primary bg-primary-soft"
          : "border-border hover:bg-accent",
      )}
    >
      {children}
    </button>
  );
}
