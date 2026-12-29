#!/usr/bin/env python3
"""에이전트 사용량과 API 환산 비용을 집계한다.

세션 기록을 전수 읽어 월별 토큰과 비용, 에이전트 시간을 낸다.
구독제로 결제했더라도 공개 API 단가로 환산하면 규모가 드러난다.
토큰은 캐시 읽기까지 포함한 처리량이다.

에이전트 시간은 세션 파일마다 기록 줄의 시각을 정렬해, 이웃한 두 줄의 간격이 ACTIVE_GAP_SECONDS 이하인
구간을 더한 값이다. 하위 에이전트와 병렬 세션은 겹쳐도 각각 더한다. 주말을 포함한 모든 날을 센다.
실제 시각은 같은 구간들을 겹치지 않게 합친 길이이고, 에이전트 시간을 이것으로 나누면
사람 1시간당 에이전트가 일한 시간이 된다. 구간은 시작 시각의 UTC 달에 넣는다.

`--daily-json` 은 같은 값을 이 기기의 현지 날짜별로 낸다. Claude Code 는 기본값으로 30일이 지난 세션 기록을
지우므로, 수집기가 날마다 이 출력을 받아 날짜별로 쌓아야 지난 기록을 잃지 않는다.
날짜별 세션 수는 그날 기록이 있는 Claude Code 와 Codex 세션 수라, 여러 날에 걸친 세션은 날마다 센다.
Codex 토큰은 세션의 누적 합계가 늘어난 만큼을 그 기록 줄의 날짜(달)에 넣는다.
Grok 토큰은 usage.json 의 세션 합계를 기준으로 턴이 끝난 날에 나눈다. 종료 시각을 모르는 몫은
세션이 시작한 날에 넣고, 날짜별 수집 중 아직 끝나지 않은 턴의 몫은 다음 수집까지 기다린다.
갈라진 세션에 복사된 부모의 턴은 빼고 센다.

Claude 기록은 `~/.claude/projects` 와 Orca 계정 프로필 폴더(`~/Library/Application Support/orca/claude-profiles/*/home/projects`)를
함께 읽는다. 프로필 폴더가 `~/.claude/projects` 를 가리키는 링크일 수 있어 같은 실제 파일은 한 번만 읽는다.

사용법:
    python3 agent_usage.py                 # 전체 기간
    python3 agent_usage.py --months 3      # 최근 3개월
    python3 agent_usage.py --json          # 기계 판독용
    python3 agent_usage.py --daily-json    # 이 기기 기록을 현지 날짜별로 낸다
    python3 agent_usage.py --totals-json --source company  # 이 기기 기록을 합계 파일로 내보낸다
    python3 agent_usage.py --merge company.json  # 내보낸 다른 기기의 합계를 더한다

단가는 아래 표가 소유한다. 모델이 바뀌면 여기를 고친다.
Claude 단가는 Anthropic 공개 가격 페이지에서, OpenAI 단가는
`codex exec` 로 물어 공개 가격 페이지를 확인한 값이다.
"""
import json, os, glob, re, argparse, collections
from datetime import datetime, timezone
from itertools import chain

CLAUDE = {  # $/1M — input, output. 캐시 쓰기 5분 1.25배, 1시간 2배, 캐시 읽기 0.1배
    "claude-opus-5": (5.0, 25.0), "claude-opus-4-8": (5.0, 25.0),
    "claude-opus-4-7": (5.0, 25.0), "claude-opus-4-6": (5.0, 25.0),
    "claude-sonnet-5": (2.0, 10.0), "claude-sonnet-4-6": (3.0, 15.0),
    "claude-haiku-4-5": (1.0, 5.0),
}
OPENAI = {  # $/1M — input, cached input, output
    "gpt-5.6-sol": (4.0, 0.40, 20.0), "gpt-5.6-terra": (2.0, 0.20, 12.0),
    "gpt-5.6-luna": (0.20, 0.02, 1.20), "gpt-5.5": (5.0, 0.50, 30.0),
    "gpt-5.4-mini": (0.75, 0.075, 4.50), "gpt-6-astra": (10.0, 1.0, 50.0),
    "gpt-5.1-codex-max": (1.25, 0.125, 10.0),
}


def claude_price(model):
    m = (model or "").lower()
    for k, v in CLAUDE.items():
        if m.startswith(k):
            return v
    for key, v in (("opus", (5.0, 25.0)), ("sonnet", (2.0, 10.0)), ("haiku", (1.0, 5.0))):
        if key in m:
            return v
    return None


CLAUDE_FIELDS = ("input", "cache_write_5m", "cache_write_1h", "cache_read", "output")
CODEX_FIELDS = ("input", "cached", "output", "total")
MONTH = re.compile(r"^\d{4}-(0[1-9]|1[0-2])$")
UNKNOWN_MODEL = "unknown"
ACTIVE_GAP_SECONDS = 300  # 이웃한 기록 줄의 간격이 이 이하이면 그 사이를 일한 시간으로 본다
GROK_PENDING_MAX_SECONDS = 24 * 60 * 60


def _int(value):
    """기록의 토큰 값. 정수가 아니면 0 으로 친다."""
    return value if isinstance(value, int) and not isinstance(value, bool) and value >= 0 else 0


def claude_usage(u):
    """usage 한 줄을 칸별 토큰으로 나눈다. 1시간 cache 쓰기는 따로 센다."""
    cw = _int(u.get("cache_creation_input_tokens"))
    detail = u.get("cache_creation") if isinstance(u.get("cache_creation"), dict) else {}
    cw_1h = min(_int(detail.get("ephemeral_1h_input_tokens")), cw)
    return dict(
        input=_int(u.get("input_tokens")),
        cache_write_5m=cw - cw_1h,
        cache_write_1h=cw_1h,
        cache_read=_int(u.get("cache_read_input_tokens")),
        output=_int(u.get("output_tokens")),
    )


def claude_cost(model, t):
    """칸별 토큰의 환산 비용. 단가를 모르면 None. cache 쓰기는 5분 1.25배, 1시간 2배, 읽기 0.1배다."""
    p = claude_price(model)
    if not p:
        return None
    pi, po = p
    return (t["input"] * pi + t["cache_write_5m"] * pi * 1.25 + t["cache_write_1h"] * pi * 2.0
            + t["cache_read"] * pi * 0.1 + t["output"] * po) / 1_000_000


def codex_cost(model, t):
    """환산 비용. input 은 cached 를 포함한 값이다. 단가를 모르면 None."""
    p = OPENAI.get(model)
    if not p:
        return None
    fresh = max(t["input"] - t["cached"], 0)
    return (fresh * p[0] + t["cached"] * p[1] + t["output"] * p[2]) / 1_000_000


def empty_month():
    return dict(claude={}, codex={}, grokTokens=0, claude_sessions=0, codex_sessions=0,
                agent_seconds=0, wall_seconds=0)


def _epoch(value):
    """기록의 timestamp 를 UTC 초로 바꾼다. 읽지 못하면 None."""
    if not isinstance(value, str) or not value:
        return None
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.timestamp()


def session_times(fp, field):
    """세션 파일에서 지정한 필드의 시각만 읽어 정렬한다."""
    times = []
    try:
        fh = open(fp, encoding="utf-8", errors="ignore")
    except OSError:
        return []
    with fh:
        for line in fh:
            if f'"{field}"' not in line:
                continue
            try:
                d = json.loads(line)
            except Exception:
                continue
            t = _epoch(d.get(field)) if isinstance(d, dict) else None
            if t is not None:
                times.append(t)
    return sorted(times)


def session_intervals(fp, field="timestamp"):
    """세션 파일 하나에서 이웃한 기록 줄의 간격이 ACTIVE_GAP_SECONDS 이하인 구간 [시작, 끝] 목록을 낸다."""
    times = session_times(fp, field)
    return [(a, b) for a, b in zip(times, times[1:]) if 0 < b - a <= ACTIVE_GAP_SECONDS]


def _month_of(epoch):
    return datetime.fromtimestamp(epoch, timezone.utc).strftime("%Y-%m")


def _local_day_of(epoch):
    return datetime.fromtimestamp(epoch, timezone.utc).astimezone().strftime("%Y-%m-%d")


def month_bucket(timestamp):
    """기록 줄 timestamp 의 UTC 달. 기존 월별 측정과 같게 문자열 앞 일곱 글자를 쓴다."""
    return str(timestamp or "")[:7]


def day_bucket(timestamp):
    """기록 줄 timestamp 의 현지 날짜. 읽지 못하면 빈 문자열이다."""
    t = _epoch(timestamp)
    return _local_day_of(t) if t is not None else ""


def scan_activity(months, files, by_day=False, grok_events=()):
    """세션 파일들의 일한 구간을 묶음(달이나 날짜)마다 `agent_seconds`(각각 더함)와 `wall_seconds`(겹치지 않게 합침)로 더한다."""
    epoch_bucket = _local_day_of if by_day else _month_of
    by_month = collections.defaultdict(list)
    sessions = chain((session_intervals(fp) for fp in files),
                     (session_intervals(fp, "ts") for fp in grok_events))
    for intervals in sessions:
        for a, b in intervals:
            start = epoch_bucket(a)
            end = epoch_bucket(b)
            if by_day and start != end:
                midnight = datetime.fromisoformat(end).timestamp()
                by_month[start].append((a, midnight))
                if midnight < b:
                    by_month[end].append((midnight, b))
            else:
                by_month[start].append((a, b))
    for month, intervals in by_month.items():
        acc = months.setdefault(month, empty_month())
        acc["agent_seconds"] += round(sum(b - a for a, b in intervals))
        wall, end = 0.0, None
        for a, b in sorted(intervals):
            if end is None or a > end:
                wall += b - a
                end = b
            elif b > end:
                wall += b - end
                end = b
        acc["wall_seconds"] += round(wall)


def claude_roots():
    """Claude 세션 기록 폴더들. `~/.claude/projects` 와 Orca 계정 프로필마다의 projects 폴더다."""
    profiles = os.path.expanduser("~/Library/Application Support/orca/claude-profiles")
    return [os.path.expanduser("~/.claude/projects")] + sorted(glob.glob(os.path.join(glob.escape(profiles), "*", "home", "projects")))


def claude_entries():
    """(root, 파일) 목록. 링크로 같은 실제 파일을 가리키면 처음 본 것만 남긴다."""
    seen, out = set(), []
    for root in claude_roots():
        for fp in sorted(glob.glob(os.path.join(glob.escape(root), "**", "*.jsonl"), recursive=True)):
            real = os.path.realpath(fp)
            if real in seen:
                continue
            seen.add(real)
            out.append((root, fp))
    return out


def claude_files():
    return [fp for _, fp in claude_entries()]


def codex_files():
    return glob.glob(os.path.expanduser("~/.codex/sessions/**/*.jsonl"), recursive=True)


def _json_object(fp):
    try:
        with open(fp, encoding="utf-8") as fh:
            value = json.load(fh)
    except (OSError, ValueError):
        return {}
    return value if isinstance(value, dict) else {}


def _grok_turn_in_progress(event_file):
    """종료 없이 하루 동안 새 이벤트가 없으면 중단된 턴으로 본다."""
    active = False
    last_event = None
    try:
        with open(event_file, encoding="utf-8", errors="ignore") as fh:
            for line in fh:
                try:
                    event = json.loads(line)
                except ValueError:
                    continue
                if not isinstance(event, dict):
                    continue
                ts = _epoch(event.get("ts"))
                if ts is not None and (last_event is None or ts > last_event):
                    last_event = ts
                if event.get("type") in ("turn_started", "turn_ended"):
                    active = event["type"] == "turn_started"
    except OSError:
        pass
    return (active and last_event is not None
            and datetime.now(timezone.utc).timestamp() - last_event < GROK_PENDING_MAX_SECONDS)


def scan_grok(months, by_day=False):
    """토큰을 더하고 다른 에이전트와 함께 시간을 잴 이벤트 파일을 돌려준다."""
    home = os.path.expanduser(os.environ.get("GROK_HOME") or "~/.grok")
    paths = sorted(glob.glob(os.path.join(glob.escape(home), "sessions", "*", "*")))
    sessions = {os.path.basename(fp): fp for fp in paths if os.path.isdir(fp)}
    usage = {sid: _json_object(os.path.join(fp, "usage.json")) for sid, fp in sessions.items()}
    epoch_bucket = _local_day_of if by_day else _month_of
    events = []
    for sid, fp in sessions.items():
        event_file = os.path.join(fp, "events.jsonl")
        events.append(event_file)
        record = usage[sid]
        if not record:
            continue
        summary = _json_object(os.path.join(fp, "summary.json"))
        session = record.get("session")
        remaining = _int(session.get("totalTokens")) if isinstance(session, dict) else 0
        parent_id = summary.get("parent_session_id")
        parent = usage.get(parent_id, {}) if isinstance(parent_id, str) and parent_id != sid else {}
        turns = record.get("turns")
        parent_turns = parent.get("turns")
        turns = turns if isinstance(turns, list) else []
        inherited = 0
        if isinstance(parent_turns, list):
            for child_turn, parent_turn in zip(turns, parent_turns):
                if child_turn != parent_turn:
                    break
                inherited += 1
        started = _epoch(summary.get("created_at"))
        if started is None:
            started = next(iter(session_times(event_file, "ts")), None)
        untimed = 0
        for index, turn in enumerate(turns):
            if not isinstance(turn, dict):
                continue
            tokens = min(remaining, _int(turn.get("totalTokens")))
            remaining -= tokens
            if index < inherited:
                continue
            ended = _epoch(turn.get("endedAt"))
            if ended is None:
                untimed += tokens
            elif tokens:
                months.setdefault(epoch_bucket(ended), empty_month())["grokTokens"] += tokens
        fallback = remaining + untimed
        if fallback and started is not None and not (by_day and _grok_turn_in_progress(event_file)):
            months.setdefault(epoch_bucket(started), empty_month())["grokTokens"] += fallback
    return events


def _add(models, model, t, fields):
    acc = models.setdefault(model, {f: 0 for f in fields})
    for f in fields:
        acc[f] += t[f]


def scan_claude(months, bucket=month_bucket):
    """Claude 세션 기록에서 묶음(달이나 날짜)·모델별 칸 합계와 세션 수를 `months` 에 더한다.

    Claude Code 는 응답 하나를 여러 줄에 나눠 쓰고 줄마다 같은 usage 를 다시 적는다.
    그래서 응답 하나를 `message.id`(없으면 `requestId`)로 한 번만 세고, 칸마다 최댓값을 쓴다.
    뒤 줄일수록 output 만 늘어나기 때문이다. 둘 다 없는 줄은 줄마다 따로 센다.
    응답의 묶음은 처음 본 줄의 시각으로 정한다.
    세션 수는 `sessionId` 로 세고, 하위 에이전트 기록(`subagents/` 아래)은 세션으로 치지 않는다.
    """
    responses = {}  # 키 → [달, 모델, 칸별 토큰]
    sessions = collections.defaultdict(set)
    for root, fp in claude_entries():
        is_subagent = "subagents" in os.path.relpath(fp, root).split(os.sep)
        try:
            fh = open(fp, encoding="utf-8", errors="ignore")
        except OSError:
            continue
        with fh:
            for n, line in enumerate(fh):
                if '"usage"' not in line:
                    continue
                try:
                    d = json.loads(line)
                    msg = d.get("message") or {}
                    u = msg.get("usage")
                    if not isinstance(u, dict):
                        continue
                    ts = bucket(d.get("timestamp"))
                    if not is_subagent:
                        sessions[ts].add(d.get("sessionId") or fp)
                    key = msg.get("id") or d.get("requestId") or (fp, n)
                    t = claude_usage(u)
                    seen = responses.get(key)
                    if seen is None:
                        responses[key] = [ts, msg.get("model") or UNKNOWN_MODEL, t]
                    else:
                        seen[2] = {f: max(seen[2][f], t[f]) for f in CLAUDE_FIELDS}
                except Exception:
                    continue  # 깨진 줄 하나만 건너뛴다
    for ts, model, t in responses.values():
        _add(months.setdefault(ts, empty_month())["claude"], model, t, CLAUDE_FIELDS)
    for ts, ids in sessions.items():
        months.setdefault(ts, empty_month())["claude_sessions"] += len(ids)


def _codex_totals(last):
    inp = _int(last.get("input_tokens"))
    out = _int(last.get("output_tokens"))
    return dict(input=inp, cached=min(_int(last.get("cached_input_tokens")), inp), output=out,
                total=max(_int(last.get("total_tokens")), inp + out))


def scan_codex(months, bucket=month_bucket, sessions_by_day=False):
    """~/.codex/sessions 의 세션마다 누적 total_token_usage 가 늘어난 만큼을 그 줄의 묶음·모델별로 `months` 에 더한다.

    누적값이 줄지 않으면 묶음마다 더한 값의 합은 마지막 누적값과 같다. 날짜별로 잴 때는 기록이 있는 날마다 세션을 센다.
    """
    for fp in glob.glob(os.path.expanduser("~/.codex/sessions/**/*.jsonl"), recursive=True):
        last, ts, model = None, None, None
        prev = {f: 0 for f in CODEX_FIELDS}
        deltas = collections.defaultdict(lambda: {f: 0 for f in CODEX_FIELDS})
        try:
            with open(fp, encoding="utf-8", errors="ignore") as fh:
                for line in fh:
                    if model is None and '"model"' in line:
                        m = re.search(r'"model"\s*:\s*"([^"]+)"', line)
                        if m:
                            model = m.group(1)
                    if '"total_token_usage"' in line:
                        try:
                            d = json.loads(line)
                        except Exception:
                            continue
                        t = ((d.get("payload") or {}).get("info") or {}).get("total_token_usage")
                        if isinstance(t, dict):
                            last, ts = t, bucket(d.get("timestamp"))
                            cur = _codex_totals(t)
                            acc = deltas[ts or "?"]
                            for f in CODEX_FIELDS:
                                acc[f] += max(cur[f] - prev[f], 0)
                            prev = cur
        except Exception:
            continue
        if not last:
            continue
        for key, t in deltas.items():
            if any(t.values()):
                _add(months.setdefault(key, empty_month())["codex"], model or UNKNOWN_MODEL, t, CODEX_FIELDS)
        for key in deltas if sessions_by_day else [ts or "?"]:
            months.setdefault(key, empty_month())["codex_sessions"] += 1


def _count(value, where):
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise ValueError(f"{where} 는 0 이상 정수여야 한다")
    return value


def _exact(obj, keys, where):
    if not isinstance(obj, dict):
        raise ValueError(f"{where} 는 객체여야 한다")
    if set(obj) != set(keys):
        raise ValueError(f"{where} 의 키는 {', '.join(keys)} 여야 한다: {', '.join(sorted(obj))}")


def _models(value, fields, where):
    if not isinstance(value, dict):
        raise ValueError(f"{where} 는 모델별 객체여야 한다")
    out = {}
    for model, t in value.items():
        _exact(t, fields, f"{where}.{model}")
        out[model] = {f: _count(t[f], f"{where}.{model}.{f}") for f in fields}
    return out


def load_totals(fp):
    """`--totals-json` 이 내보낸 합계 파일을 읽어 (source, months) 를 돌려준다. 꼴이 다르면 ValueError.

    파일 하나는 한 기기의 기록이라는 전제다. 같은 기기의 세션을 여기서 다시 더하면 두 번 센다.
    """
    with open(fp, encoding="utf-8") as fh:
        d = json.load(fh)
    _exact(d, ("source", "months"), "합계 파일")
    if not isinstance(d["source"], str) or not d["source"]:
        raise ValueError("source 는 빈 값이 아닌 문자열이어야 한다")
    if not isinstance(d["months"], dict):
        raise ValueError("months 는 객체여야 한다")
    months = {}
    for month, m in d["months"].items():
        if not MONTH.match(month):
            raise ValueError(f"months 의 키는 YYYY-MM 이어야 한다: {month}")
        if isinstance(m, dict):
            m = {"grokTokens": 0, **m}
        _exact(m, ("claude", "codex", "grokTokens", "claude_sessions", "codex_sessions", "agent_seconds", "wall_seconds"), month)
        codex = _models(m["codex"], CODEX_FIELDS, f"{month}.codex")
        for model, t in codex.items():
            if t["cached"] > t["input"] or t["total"] < t["input"] + t["output"]:
                raise ValueError(f"{month}.codex.{model} 는 cached <= input, total >= input + output 이어야 한다")
        months[month] = dict(
            claude=_models(m["claude"], CLAUDE_FIELDS, f"{month}.claude"),
            codex=codex,
            grokTokens=_count(m["grokTokens"], f"{month}.grokTokens"),
            claude_sessions=_count(m["claude_sessions"], f"{month}.claude_sessions"),
            codex_sessions=_count(m["codex_sessions"], f"{month}.codex_sessions"),
            agent_seconds=_count(m["agent_seconds"], f"{month}.agent_seconds"),
            wall_seconds=_count(m["wall_seconds"], f"{month}.wall_seconds"),
        )
    return d["source"], months


def merge_totals(months, extra):
    """합계 파일의 달별 값을 `months` 에 더한다."""
    for month, m in extra.items():
        acc = months.setdefault(month, empty_month())
        for model, t in m["claude"].items():
            _add(acc["claude"], model, t, CLAUDE_FIELDS)
        for model, t in m["codex"].items():
            _add(acc["codex"], model, t, CODEX_FIELDS)
        acc["claude_sessions"] += m["claude_sessions"]
        acc["codex_sessions"] += m["codex_sessions"]
        acc["grokTokens"] += m["grokTokens"]
        acc["agent_seconds"] += m["agent_seconds"]
        # 다른 기기와 겹친 시각은 합계 파일로 알 수 없어 그대로 더한다. 실제 시각이 커져 배수는 작게 나온다.
        acc["wall_seconds"] += m["wall_seconds"]


def month_row(month, m):
    """달 하나의 칸 합계를 측정 계약의 한 줄로 바꾼다. 단가는 이 파일의 표로 환산한다."""
    tok = dict(claude=0, codex=0)
    cost = dict(claude=0.0, codex=0.0)
    unknown = m["grokTokens"]
    for kind, fields, total_of, cost_of in (
        ("claude", CLAUDE_FIELDS, lambda t: sum(t[f] for f in CLAUDE_FIELDS), claude_cost),
        ("codex", CODEX_FIELDS, lambda t: t["total"], codex_cost),
    ):
        for model, t in m[kind].items():
            total = total_of(t)
            tok[kind] += total
            c = cost_of(model, t)
            if c is None:
                unknown += total
            else:
                cost[kind] += c
    return dict(
        month=month.replace("-", "."),
        claude_tokens=tok["claude"], codex_tokens=tok["codex"], grokTokens=m["grokTokens"],
        claude_cost=round(cost["claude"], 2), codex_cost=round(cost["codex"], 2),
        sessions=m["claude_sessions"] + m["codex_sessions"],
        unpriced_tokens=unknown,
        agent_hours=round(m["agent_seconds"] / 3600, 1),
        wall_hours=round(m["wall_seconds"] / 3600, 1),
    )


DAY = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def daily_rows():
    """이 기기 기록을 현지 날짜별 측정 줄로 낸다. 시간은 반올림 없이 초로 둔다."""
    data = {}
    scan_claude(data, day_bucket)
    scan_codex(data, day_bucket, sessions_by_day=True)
    grok_events = scan_grok(data, by_day=True)
    scan_activity(data, claude_files() + codex_files(), by_day=True, grok_events=grok_events)
    rows = []
    for day in sorted(d for d in data if DAY.match(d)):
        row = month_row(day, data[day])
        rows.append(dict(
            date=day,
            claude_tokens=row["claude_tokens"], codex_tokens=row["codex_tokens"],
            grokTokens=row["grokTokens"],
            claude_cost=row["claude_cost"], codex_cost=row["codex_cost"],
            sessions=row["sessions"], unpriced_tokens=row["unpriced_tokens"],
            agent_seconds=data[day]["agent_seconds"], wall_seconds=data[day]["wall_seconds"],
        ))
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--months", type=int, default=0, help="최근 N개월만 (0이면 전체)")
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--merge", action="append", default=[], metavar="FILE",
                    help="--totals-json 으로 내보낸 다른 기기의 합계를 더한다. 파일 하나는 한 기기의 기록이어야 한다")
    ap.add_argument("--totals-json", action="store_true",
                    help="이 기기 기록을 --merge 가 읽는 합계 파일 꼴로 낸다. --source 가 필요하다")
    ap.add_argument("--source", help="--totals-json 이 적을 기기 이름")
    ap.add_argument("--daily-json", action="store_true", help="이 기기 기록을 현지 날짜별로 낸다. 다른 옵션과 같이 쓰지 않는다")
    args = ap.parse_args()

    if args.daily_json:
        if args.merge or args.json or args.totals_json or args.months:
            ap.error("--daily-json 은 다른 옵션과 같이 쓰지 않는다")
        print(json.dumps(dict(days=daily_rows()), ensure_ascii=False, indent=1))
        return

    if args.totals_json and (args.merge or args.json or not args.source):
        ap.error("--totals-json 은 --source 와 함께 쓰고 --merge, --json 과 같이 쓰지 않는다")
    extra, sources = [], set()
    for fp in args.merge:
        try:
            source, months_ = load_totals(fp)
        except (OSError, ValueError) as e:
            ap.error(f"--merge {fp}: {e}")
        if source in sources:
            ap.error(f"--merge: source 가 겹친다: {source}")
        sources.add(source)
        extra.append(months_)

    data = {}
    scan_claude(data)
    scan_codex(data)
    grok_events = scan_grok(data)
    scan_activity(data, claude_files() + codex_files(), grok_events=grok_events)
    months = sorted(m for m in data if MONTH.match(m))
    if args.months:
        months = months[-args.months:]

    if args.totals_json:
        print(json.dumps(dict(source=args.source, months={m: data[m] for m in months}), ensure_ascii=False, indent=1))
        return

    for e in extra:
        merge_totals(data, e)
    months = sorted(m for m in data if MONTH.match(m))
    if args.months:
        months = months[-args.months:]

    rows, tt = [], dict(tok=0, grok=0, cc=0.0, cx=0.0, sess=0, unknown=0, agent=0.0, wall=0.0)
    for m in months:
        row = month_row(m, data[m])
        rows.append(row)
        tt["tok"] += row["claude_tokens"] + row["codex_tokens"] + row["grokTokens"]
        tt["grok"] += row["grokTokens"]
        tt["cc"] += row["claude_cost"]
        tt["cx"] += row["codex_cost"]
        tt["sess"] += row["sessions"]
        tt["unknown"] += row["unpriced_tokens"]
        tt["agent"] += data[m]["agent_seconds"] / 3600
        tt["wall"] += data[m]["wall_seconds"] / 3600

    if args.json:
        print(json.dumps(dict(months=rows, total=dict(
            tokens=tt["tok"], grokTokens=tt["grok"], claude_cost=round(tt["cc"], 2), codex_cost=round(tt["cx"], 2),
            total_cost=round(tt["cc"] + tt["cx"], 2), sessions=tt["sess"],
            unpriced_tokens=tt["unknown"],
            agent_hours=round(tt["agent"], 1), wall_hours=round(tt["wall"], 1),
        )), ensure_ascii=False, indent=1))
        return

    print(f"{'월':9s} {'Claude':>14s} {'Codex':>14s} {'Grok':>14s} {'세션':>7s} {'환산 비용':>12s} {'에이전트 시간':>10s} {'실제 시각':>8s}")
    for r in rows:
        cost = r["claude_cost"] + r["codex_cost"]
        print(f"{r['month']:9s} {r['claude_tokens']:>14,} {r['codex_tokens']:>14,} {r['grokTokens']:>14,} {r['sessions']:>7,} ${cost:>11,.0f}"
              f" {r['agent_hours']:>9,.1f}h {r['wall_hours']:>8,.1f}h")
    print()
    print(f"총 토큰      {tt['tok']:,} ({tt['tok']/1e9:.1f}B)")
    print(f"총 세션      {tt['sess']:,}")
    print(f"에이전트 시간 {tt['agent']:,.1f}h (실제 시각 {tt['wall']:,.1f}h)")
    print(f"환산 비용    ${tt['cc']+tt['cx']:,.0f}  (Claude ${tt['cc']:,.0f} + Codex ${tt['cx']:,.0f})")
    if tt["unknown"]:
        print(f"단가 미상    {tt['unknown']:,} 토큰 ({tt['unknown']/tt['tok']*100:.1f}%) — 비용에서 제외")


if __name__ == "__main__":
    main()
