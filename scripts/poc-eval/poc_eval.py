#!/usr/bin/env python3
"""BE-310 (EPIC-34): wyniki PoC voicebota ElevenLabs. TYLKO ODCZYT.

Laczy eksport z naszej bazy (poc-eval-export.sql) z danymi rozmow z ElevenLabs
(wylacznie GET /v1/convai/conversations/{id}) i drukuje wyniki per rozmowa oraz zbiorcze.
Opcjonalnie dolacza arkusz pomiarowy wypelniony przez rozmawiajacych (poc-measurement-sheet.csv).

Uzycie (bez zewnetrznych bibliotek, Python 3.9+):

  python3 scripts/poc-eval/poc_eval.py --db-export /tmp/poc-export.json --fetch \
      --key-file .env.elevenlabs.local --sheet wypelniony-arkusz.csv \
      --reference-sets scripts/poc-eval/reference-sets.json \
      --latency-csv opoznienia-z-nagran.csv

Klucz API: zmienna srodowiskowa ELEVENLABS_API_KEY albo linia ELEVENLABS_API_KEY=... w pliku
podanym w --key-file (czytany dopiero przy uruchomieniu; zalecany osobny klucz tylko do odczytu rozmow).
Klucz nigdy nie jest drukowany ani zapisywany.

Prywatnosc: skrypt nie drukuje numerow telefonow (ich nie pobiera) ani tresci transkryptow.
Tresc wypowiedzi klienta jest uzywana tylko w pamieci do liczenia WER; wydruk wypowiedzi
wymaga jawnej flagi --show-user-turns <call_id|conversation_id>.

Bez --fetch i bez --conversations-dir raport powstaje wylacznie z eksportu bazy
(bez kosztow USD, opoznien per tura i WER).
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import os
import re
import statistics
import sys
import unicodedata
import urllib.error
import urllib.request
from collections import Counter
from datetime import datetime
from pathlib import Path
from typing import Any, Callable, Iterable

API_BASE = "https://api.elevenlabs.io"
CONVERSATION_ID_RE = re.compile(r"^[A-Za-z0-9_\-]{4,128}$")
ESCALATE_TOOL = "escalate"
# Nazwy metryk tury nie sa wymienione w OpenAPI (to slownik dowolnych kluczy). Podane z pamieci
# dokumentacji; skrypt i tak raportuje WSZYSTKIE klucze, ktore faktycznie wystapia.
SERVER_LATENCY_KEYS = (
    "convai_asr_trailing_service_latency",
    "convai_llm_service_ttfb",
    "convai_tts_service_ttfb",
)


class ApiError(Exception):
    """Blad odczytu z ElevenLabs. Komunikat nie zawiera klucza ani tresci odpowiedzi."""


# --------------------------------------------------------------------------- klucz API

def load_api_key(env: dict[str, str] | None = None, key_file: str | None = None) -> str:
    env = os.environ if env is None else env
    key = (env.get("ELEVENLABS_API_KEY") or "").strip()
    if not key and key_file:
        try:
            lines = Path(key_file).read_text(encoding="utf-8").splitlines()
        except OSError as e:
            raise ApiError(f"nie mozna odczytac pliku z kluczem ({type(e).__name__})") from None
        for line in lines:
            m = re.match(r"^\s*(?:export\s+)?ELEVENLABS_API_KEY\s*=\s*(.*?)\s*$", line)
            if m:
                key = m.group(1).strip().strip("'\"")
    if not key:
        raise ApiError("brak ELEVENLABS_API_KEY (zmienna srodowiskowa lub --key-file)")
    return key


def fetch_conversation(conversation_id: str, api_key: str,
                       opener: Callable[..., Any] | None = None,
                       timeout: float = 30.0) -> tuple[dict[str, Any], int]:
    """GET jednej rozmowy. Zwraca (json, rozmiar odpowiedzi w bajtach). Jedyne wywolanie sieciowe skryptu."""
    if not CONVERSATION_ID_RE.match(conversation_id or ""):
        raise ApiError("niepoprawny conversation_id")
    opener = opener or urllib.request.urlopen  # rozwiazywane przy wywolaniu (podmiana w testach)
    request = urllib.request.Request(
        f"{API_BASE}/v1/convai/conversations/{conversation_id}",
        headers={"xi-api-key": api_key, "Accept": "application/json"},
        method="GET",
    )
    try:
        with opener(request, timeout=timeout) as response:
            raw = response.read()
    except urllib.error.HTTPError as e:
        code = e.code
        e.close()
        raise ApiError(f"HTTP {code} dla rozmowy {conversation_id[:8]}...") from None
    except (urllib.error.URLError, OSError, TimeoutError) as e:
        raise ApiError(f"blad sieci ({type(e).__name__}) dla rozmowy {conversation_id[:8]}...") from None
    try:
        return json.loads(raw), len(raw)
    except ValueError:
        raise ApiError(f"odpowiedz nie jest JSON dla rozmowy {conversation_id[:8]}...") from None


# --------------------------------------------------------------------------- parsowanie

def _num(value: Any) -> float | None:
    if isinstance(value, bool) or value is None:
        return None
    if isinstance(value, (int, float)):
        return float(value)
    try:
        return float(str(value).replace(",", "."))
    except ValueError:
        return None


def _ts(value: Any) -> datetime | None:
    if not value:
        return None
    text = str(value).strip().replace("Z", "+00:00")
    # PostgreSQL zwraca "2026-12-10T08:01:02.123456+00:00" lub z dopiskiem strefy "+00".
    text = re.sub(r"([+-]\d{2})$", r"\1:00", text)
    try:
        return datetime.fromisoformat(text)
    except ValueError:
        return None


def parse_db_export(text: str) -> list[dict[str, Any]]:
    """Wynik poc-eval-export.sql (tablica JSON) -> lista znormalizowanych slownikow."""
    text = text.strip()
    data = json.loads(text) if text else []
    if not isinstance(data, list):
        raise ValueError("eksport bazy musi byc tablica JSON")
    calls = []
    for row in data:
        started = _ts(row.get("voicebot_started_at"))
        ended = _ts(row.get("voicebot_ended_at"))
        queue = _ts(row.get("queue_started_at"))
        agent = _ts(row.get("agent_started_at"))
        calls.append({
            "contact_id": str(row.get("contact_id") or ""),
            "contact_status": row.get("contact_status"),
            "started_at": started,
            "conversation_id": row.get("conversation_id") or None,
            "outcome": row.get("outcome") or None,
            "duration_secs": _num(row.get("call_duration_secs")),
            "cost_credits": _num(row.get("cost")),
            "termination_reason": row.get("termination_reason") or None,
            "has_reason": bool(row.get("has_handoff_reason")),
            "has_summary": bool(row.get("has_handoff_summary")),
            "collected_data_keys": int(row.get("collected_data_keys") or 0),
            "transcript_rows": int(row.get("transcript_rows") or 0),
            "transcript_chars": int(row.get("transcript_chars") or 0),
            "agent_answered": agent is not None,
            "bot_to_queue_secs": _diff(queue, ended),
            "queue_to_agent_secs": _diff(agent, queue),
            "same_callsid_contacts": int(row.get("same_callsid_contacts") or 1),
        })
    return calls


def _diff(later: datetime | None, earlier: datetime | None) -> float | None:
    if later is None or earlier is None:
        return None
    return (later - earlier).total_seconds()


def parse_conversation(data: dict[str, Any], response_bytes: int | None = None) -> dict[str, Any]:
    """Odpowiedz GET /v1/convai/conversations/{id} -> pola potrzebne do ewaluacji."""
    metadata = data.get("metadata") or {}
    charging = metadata.get("charging") or {}
    transcript = data.get("transcript") or []
    user_turns: list[str] = []
    turn_metrics: list[dict[str, float]] = []
    escalate_time: float | None = None
    escalate_status: str | None = None
    interrupted = 0
    for item in transcript:
        role = item.get("role")
        message = item.get("message")
        if role == "user" and isinstance(message, str) and message.strip():
            user_turns.append(message)
        if role == "agent":
            metrics = ((item.get("conversation_turn_metrics") or {}).get("metrics")) or {}
            parsed = {k: v for k, v in ((k, _num((rec or {}).get("elapsed_time"))) for k, rec in metrics.items())
                      if v is not None}
            if parsed:
                turn_metrics.append(parsed)
            if item.get("interrupted"):
                interrupted += 1
        for call in item.get("tool_calls") or []:
            if call.get("tool_name") == ESCALATE_TOOL and escalate_time is None:
                escalate_time = _num(item.get("time_in_call_secs"))
        for result in item.get("tool_results") or []:
            if result.get("tool_name") == ESCALATE_TOOL:
                escalate_status = _escalate_status(result.get("result_value"))
    phone = metadata.get("phone_call") or {}
    return {
        "status": data.get("status"),
        "duration_secs": _num(metadata.get("call_duration_secs")),
        "cost_credits": _num(metadata.get("cost")),
        "cost_usd": _num(metadata.get("cost_fiat")),
        "llm_price_usd": _num(charging.get("llm_price")),
        "free_minutes_consumed": _num(charging.get("free_minutes_consumed")) or 0.0,
        "dev_discount": bool(charging.get("dev_discount")),
        "is_burst": bool(charging.get("is_burst")),
        "termination_reason": metadata.get("termination_reason") or None,
        "main_language": metadata.get("main_language"),
        "call_result": phone.get("call_result"),
        "has_audio": bool(data.get("has_audio")),
        "user_turns": user_turns,
        "agent_message_count": data.get("agent_message_count"),
        "user_message_count": data.get("user_message_count"),
        "turn_metrics": turn_metrics,
        "interrupted_agent_turns": interrupted,
        "escalate_called": escalate_time is not None or escalate_status is not None,
        "escalate_time_secs": escalate_time,
        "escalate_status": escalate_status,
        "version_id": data.get("version_id"),
        "response_bytes": response_bytes,
    }


def _escalate_status(result_value: Any) -> str | None:
    """Wynik narzedzia to nasz JSON {"status": "transferred|..."}; inna tresc nie jest zwracana."""
    if not isinstance(result_value, str):
        return None
    try:
        status = json.loads(result_value).get("status")
    except (ValueError, AttributeError):
        return None
    return status if isinstance(status, str) and re.fullmatch(r"[a-z_]{1,32}", status) else None


# --------------------------------------------------------------------------- WER

def normalize_words(text: str) -> list[str]:
    text = unicodedata.normalize("NFKC", text).lower()
    return re.sub(r"[^\w]+|_", " ", text).split()


def wer(reference: str, hypothesis: str) -> tuple[int, int]:
    """(liczba bledow slow wg Levenshteina, liczba slow wzorca). Wzorzec pusty -> (len(hyp), 0)."""
    ref, hyp = normalize_words(reference), normalize_words(hypothesis)
    prev = list(range(len(hyp) + 1))
    for i, r in enumerate(ref, 1):
        cur = [i]
        for j, h in enumerate(hyp, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (r != h)))
        prev = cur
    return prev[-1], len(ref)


# --------------------------------------------------------------------------- statystyki

def percentile(values: Iterable[float], p: float) -> float | None:
    """Percentyl metoda najblizszej rangi (dla malych prob bez interpolacji)."""
    data = sorted(values)
    if not data:
        return None
    return data[max(0, math.ceil(p / 100 * len(data)) - 1)]


def describe(values: list[float]) -> dict[str, float | int | None]:
    return {
        "n": len(values),
        "median": statistics.median(values) if values else None,
        "p95": percentile(values, 95),
        "max": max(values) if values else None,
    }


def merge_call(db: dict[str, Any], api: dict[str, Any] | None,
               list_usd_per_min: float | None = None,
               usd_per_credit: float | None = None) -> dict[str, Any]:
    """Jeden wiersz wynikowy: baza + (opcjonalnie) ElevenLabs."""
    call = dict(db)
    call["api"] = api
    duration = db["duration_secs"]
    if duration is None and api:
        duration = api["duration_secs"]
    call["duration_secs"] = duration
    credits = db["cost_credits"] if db["cost_credits"] is not None else (api or {}).get("cost_credits")
    call["cost_credits"] = credits
    minutes = duration / 60 if duration is not None else None
    call["minutes"] = minutes
    usd_reported = (api or {}).get("cost_usd")
    call["usd_reported"] = usd_reported
    llm = (api or {}).get("llm_price_usd")
    call["usd_list"] = (minutes * list_usd_per_min + llm
                        if minutes is not None and list_usd_per_min is not None and llm is not None else None)
    call["usd_from_credits"] = credits * usd_per_credit if credits is not None and usd_per_credit else None
    call["escalate_called"] = bool(api and api["escalate_called"]) or db["outcome"] == "ESCALATED"
    call["handoff_success"] = db["outcome"] == "ESCALATED" and db["agent_answered"]
    call["context_ok"] = db["has_reason"] and db["has_summary"]
    lag = None
    if api and api["escalate_time_secs"] is not None and duration is not None and call["handoff_success"]:
        lag = max(0.0, duration - api["escalate_time_secs"])
    call["redirect_lag_est_secs"] = lag
    return call


def usd_basis(call: dict[str, Any]) -> float | None:
    """Koszt USD do progu: zgloszony przez ElevenLabs, w kolejnosci: cost_fiat, lista cen, kredyty x cena."""
    for key in ("usd_reported", "usd_list", "usd_from_credits"):
        if call.get(key) is not None:
            return call[key]
    return None


def aggregate(calls: list[dict[str, Any]], handoff_calls: list[dict[str, Any]] | None = None) -> dict[str, Any]:
    """Wyniki zbiorcze. handoff_calls = rozmowy liczone jako proby przekazania (domyslnie: z eskalacja)."""
    attempts = handoff_calls if handoff_calls is not None else [c for c in calls if c["escalate_called"]]
    successes = [c for c in attempts if c["handoff_success"]]
    cost_calls = [c for c in calls if usd_basis(c) is not None and c["minutes"]]
    credit_calls = [c for c in calls if c["cost_credits"] is not None and c["minutes"]]
    metric_values: dict[str, list[float]] = {}
    summed: list[float] = []
    for c in calls:
        for turn in (c["api"] or {}).get("turn_metrics", []):
            for key, value in turn.items():
                metric_values.setdefault(key, []).append(value)
            if all(k in turn for k in SERVER_LATENCY_KEYS):
                summed.append(sum(turn[k] for k in SERVER_LATENCY_KEYS))
    total_min = sum(c["minutes"] for c in cost_calls)
    credit_min = sum(c["minutes"] for c in credit_calls)
    usd_per_call = [usd_basis(c) for c in cost_calls]
    return {
        "calls": len(calls),
        "calls_with_api_data": sum(1 for c in calls if c["api"]),
        "outcomes": dict(Counter(c["outcome"] or "BRAK" for c in calls)),
        "contact_status": dict(Counter(str(c["contact_status"]) for c in calls)),
        "termination_reasons": dict(Counter(c["termination_reason"] or "BRAK" for c in calls)),
        "handoff": {
            "attempts": len(attempts),
            "successes": len(successes),
            "rate": len(successes) / len(attempts) if attempts else None,
            "context_ok": sum(1 for c in successes if c["context_ok"]),
            "bot_to_queue_secs": describe([c["bot_to_queue_secs"] for c in attempts
                                           if c["bot_to_queue_secs"] is not None]),
            "queue_to_agent_secs": describe([c["queue_to_agent_secs"] for c in successes
                                             if c["queue_to_agent_secs"] is not None]),
            "redirect_lag_est_secs": describe([c["redirect_lag_est_secs"] for c in attempts
                                               if c["redirect_lag_est_secs"] is not None]),
        },
        "cost": {
            "calls_with_usd": len(cost_calls),
            "usd_total": sum(usd_per_call) if usd_per_call else None,
            "usd_per_call_mean": statistics.mean(usd_per_call) if usd_per_call else None,
            "usd_per_call_p95": percentile(usd_per_call, 95),
            "usd_per_minute": sum(usd_per_call) / total_min if total_min else None,
            "minutes_total": total_min or None,
            "calls_with_credits": len(credit_calls),
            "credits_per_call_mean": (statistics.mean(c["cost_credits"] for c in credit_calls)
                                      if credit_calls else None),
            "credits_per_minute": (sum(c["cost_credits"] for c in credit_calls) / credit_min
                                   if credit_min else None),
            "discounted_calls": sum(1 for c in calls if c["api"] and
                                    (c["api"]["free_minutes_consumed"] > 0 or c["api"]["dev_discount"])),
        },
        "latency_server_side": {
            "per_metric": {k: describe(v) for k, v in sorted(metric_values.items())},
            "sum_of_known_keys": describe(summed),
        },
        "transcripts": {
            "with_transcript": sum(1 for c in calls if c["transcript_rows"] > 0),
            "calls": len(calls),
        },
        "duplicate_callsid_contacts": sum(1 for c in calls if c["same_callsid_contacts"] > 1),
        "max_response_bytes": max((c["api"]["response_bytes"] for c in calls
                                   if c["api"] and c["api"]["response_bytes"]), default=None),
    }


# --------------------------------------------------------------------------- arkusz

def _truthy(value: str | None) -> bool | None:
    v = (value or "").strip().lower()
    if v in ("t", "tak", "y", "yes", "true", "1", "ok"):
        return True
    if v in ("n", "nie", "no", "false", "0", "fail"):
        return False
    return None


def _count(value: str | None) -> int | None:
    try:
        return int((value or "").strip())
    except ValueError:
        return None


def read_sheet(path: str) -> list[dict[str, str]]:
    with open(path, encoding="utf-8-sig", newline="") as f:
        return [{(k or "").strip(): (v or "").strip() for k, v in row.items()} for row in csv.DictReader(f)]


def aggregate_sheet(rows: list[dict[str, str]]) -> dict[str, Any]:
    """Wskazniki z recznie wypelnianych kolumn arkusza (wiersze bez wypelnienia sa pomijane)."""
    def rate(selected: list[bool | None]) -> dict[str, Any]:
        known = [x for x in selected if x is not None]
        return {"ok": sum(known), "n": len(known), "rate": sum(known) / len(known) if known else None}

    def total(field: str, rows_: list[dict[str, str]]) -> int:
        return sum(v for v in (_count(r.get(field)) for r in rows_) if v is not None)

    handoff = [r for r in rows if r.get("scenario_type") == "H" and r.get("handoff_result")]
    h_ok = [r for r in handoff if r["handoff_result"].upper() == "OK"]
    gaps = [g for g in (_num(r.get("announce_to_wait_audio_s")) for r in h_ok) if g is not None]
    intent_rows = [r for r in rows if r.get("scenario_type") in ("R", "H") and r.get("intent_ok")]
    n_rows = [r for r in rows if r.get("scenario_type") == "N"]
    context_rows = [r for r in h_ok if r.get("context_ok")]
    collected = [r for r in h_ok if r.get("scenario_code") == "H3" and r.get("collected_data_ok")]
    return {
        "rows": len(rows),
        "rows_filled": sum(1 for r in rows if r.get("start_time")),
        "intent": rate([_truthy(r["intent_ok"]) for r in intent_rows]),
        "dictated": {"correct": total("dictated_correct", n_rows), "total": total("dictated_total", n_rows)},
        "bot_read": {"correct": total("bot_read_correct", n_rows), "total": total("bot_read_total", n_rows),
                     "amount_errors": total("amount_errors", n_rows)},
        "handoff": {
            "attempts": len(handoff),
            "ok": len(h_ok),
            "dropped": sum(1 for r in handoff if _truthy(r.get("dropped")) or r["handoff_result"].upper() == "DROPPED"),
            "no_two_way_audio": sum(1 for r in h_ok if _truthy(r.get("audio_both_ways")) is False),
        },
        "announce_to_wait_audio_s": describe(gaps),
        "context": rate([_truthy(r["context_ok"]) for r in context_rows]),
        "collected_data_h3": rate([_truthy(r["collected_data_ok"]) for r in collected]),
        "goodbye": rate([_truthy(r["bot_goodbye_ok"]) for r in rows if r.get("bot_goodbye_ok")
                         and r["bot_goodbye_ok"].upper() != "NA"]),
        "provider_failure": rate([_truthy(r["queued_ok"]) for r in rows if r.get("scenario_type") == "P"
                                  and r.get("queued_ok")]),
    }


def aggregate_latency_csv(path: str) -> dict[str, Any]:
    """Opoznienia zmierzone z nagran: kolumny call_id, turn, gap_s (opcjonalnie kind: turn|handoff)."""
    gaps: list[float] = []
    with open(path, encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            if (row.get("kind") or "turn").strip().lower() != "turn":
                continue
            value = _num(row.get("gap_s"))
            if value is not None:
                gaps.append(value)
    return describe(gaps)


def wer_by_call(sheet: list[dict[str, str]], reference_sets: dict[str, list[str]],
                user_turns_by_key: dict[str, list[str]]) -> dict[str, Any]:
    """WER z wierszy R arkusza: wypowiedzi klienta z transkryptu ElevenLabs vs zdania wzorcowe."""
    per_env: dict[str, list[int]] = {}
    per_call: dict[str, float] = {}
    total_err = total_ref = 0
    for row in sheet:
        set_code = row.get("reference_set")
        key = row.get("conversation_id") or row.get("contact_id")
        if row.get("scenario_type") != "R" or set_code not in reference_sets or key not in user_turns_by_key:
            continue
        errors, ref_len = wer(" ".join(reference_sets[set_code]), " ".join(user_turns_by_key[key]))
        total_err += errors
        total_ref += ref_len
        per_call[row.get("call_id") or key[:8]] = errors / ref_len if ref_len else float("nan")
        env = per_env.setdefault(row.get("environment") or "?", [0, 0])
        env[0] += errors
        env[1] += ref_len
    return {
        "calls": len(per_call),
        "wer": total_err / total_ref if total_ref else None,
        "ref_words": total_ref,
        "per_call": per_call,
        "per_environment": {k: (v[0] / v[1] if v[1] else None) for k, v in per_env.items()},
    }


def match_sheet_to_calls(sheet: list[dict[str, str]], calls: list[dict[str, Any]]) -> list[tuple[dict[str, str], dict[str, Any]]]:
    """Wiersz arkusza -> rozmowa po conversation_id albo contact_id (pelnym lub poczatku min. 8 znakow)."""
    pairs = []
    for row in sheet:
        cid = (row.get("conversation_id") or "").strip()
        kid = (row.get("contact_id") or "").strip().lower()
        for call in calls:
            if (cid and call["conversation_id"] == cid) or (
                    len(kid) >= 8 and call["contact_id"].lower().startswith(kid)):
                pairs.append((row, call))
                break
    return pairs


# --------------------------------------------------------------------------- wydruk

def _f(value: Any, digits: int = 2, unit: str = "") -> str:
    if value is None or (isinstance(value, float) and math.isnan(value)):
        return "brak"
    return f"{value:.{digits}f}{unit}" if isinstance(value, float) else f"{value}{unit}"


def _d(stats: dict[str, Any], unit: str = " s") -> str:
    if not stats["n"]:
        return "brak danych"
    return (f"n={stats['n']}, mediana {_f(float(stats['median']), 2, unit)}, "
            f"p95 {_f(float(stats['p95']), 2, unit)}, max {_f(float(stats['max']), 2, unit)}")


def render_per_call(calls: list[dict[str, Any]]) -> str:
    header = ("contact   start (UTC)       wynik             status     czas[s] kredyty  USD     "
              "przek. ctx  kolejka->agent[s] transkr. dup")
    lines = [header, "-" * len(header)]
    for c in calls:
        usd = usd_basis(c)
        handoff = "TAK" if c["handoff_success"] else ("nie" if c["escalate_called"] else "-")
        lines.append(
            f"{c['contact_id'][:8]:<9} {c['started_at'].strftime('%m-%d %H:%M:%S') if c['started_at'] else '?':<17} "
            f"{(c['outcome'] or '-'):<17} {str(c['contact_status'] or '-'):<10} {_f(c['duration_secs'], 0):>7} "
            f"{_f(c['cost_credits'], 0):>7}  {_f(usd, 3):>6}  {handoff:<6} "
            f"{('ok' if c['context_ok'] else 'brak') if c['escalate_called'] else '-':<5} "
            f"{_f(c['queue_to_agent_secs'], 1):>17} {c['transcript_rows']:>7} {c['same_callsid_contacts']:>3}")
    return "\n".join(lines)


def render_aggregate(agg: dict[str, Any]) -> str:
    h, cost = agg["handoff"], agg["cost"]
    rate = f"{h['successes']}/{h['attempts']}" + (f" ({h['rate']:.0%})" if h["rate"] is not None else "")
    out = [
        f"Rozmowy: {agg['calls']} (z danymi ElevenLabs: {agg['calls_with_api_data']})",
        f"Wyniki etapu VOICEBOT: {agg['outcomes']}",
        f"Statusy kontaktu: {agg['contact_status']}",
        f"Powody zakonczenia: {agg['termination_reasons']}",
        "",
        f"Przekazanie do konsultanta: sukces {rate}; kontekst (powod+streszczenie) przy udanych: "
        f"{h['context_ok']}/{h['successes']}",
        f"  etap bota -> kolejka (baza): {_d(h['bot_to_queue_secs'])}",
        f"  kolejka -> odebranie przez konsultanta (zawiera klikniecie czlowieka): {_d(h['queue_to_agent_secs'])}",
        f"  szacunek do przekierowania = czas rozmowy - moment wywolania escalate (rozdzielczosc 1 s, +-1 s): "
        f"{_d(h['redirect_lag_est_secs'])}",
        "",
        f"Koszt (rozmowy z danymi: {cost['calls_with_usd']}, lacznie {_f(cost['minutes_total'], 1)} min, "
        f"rozmowy ze znizka/darmowymi minutami: {cost['discounted_calls']}):",
        f"  USD na rozmowe: srednia {_f(cost['usd_per_call_mean'], 3)}, p95 {_f(cost['usd_per_call_p95'], 3)}; "
        f"USD na minute (suma/suma): {_f(cost['usd_per_minute'], 3)}",
        f"  kredyty (pole `cost`, liczba calkowita, NIE USD): srednio {_f(cost['credits_per_call_mean'], 1)} "
        f"na rozmowe, {_f(cost['credits_per_minute'], 1)} na minute",
        "",
        "Opoznienie po stronie serwera ElevenLabs (metryki tur; NIE jest to opoznienie slyszane przez klienta):",
    ]
    per_metric = agg["latency_server_side"]["per_metric"]
    out += [f"  {k}: {_d(v)}" for k, v in per_metric.items()] or ["  brak metryk tur w odpowiedziach"]
    out.append(f"  suma kluczy {', '.join(SERVER_LATENCY_KEYS)}: {_d(agg['latency_server_side']['sum_of_known_keys'])}")
    t = agg["transcripts"]
    out += [
        "",
        f"Transkrypt zapisany w naszej bazie: {t['with_transcript']}/{t['calls']}",
        f"Kontakty z powtorzonym CallSid (BE-317): {agg['duplicate_callsid_contacts']}",
        f"Najwiekszy rozmiar odpowiedzi API [B] (przyblizenie payloadu post-call; limit 2 MB): "
        f"{_f(agg['max_response_bytes'])}",
    ]
    return "\n".join(out)


def render_sheet(s: dict[str, Any], w: dict[str, Any] | None, latency: dict[str, Any] | None) -> str:
    def r(x: dict[str, Any]) -> str:
        return f"{x['ok']}/{x['n']}" + (f" ({x['rate']:.0%})" if x["rate"] is not None else "")

    dictated, read = s["dictated"], s["bot_read"]
    h = s["handoff"]
    out = [
        f"Arkusz: wierszy {s['rows']}, wypelnionych {s['rows_filled']}",
        f"Intencja rozpoznana (R+H): {r(s['intent'])}",
        f"Liczby dyktowane przez klienta: {dictated['correct']}/{dictated['total']}",
        f"Liczby czytane przez bota: {read['correct']}/{read['total']}, bledy w kwotach: {read['amount_errors']}",
        f"Przekazanie (proby H): {h['ok']}/{h['attempts']} udanych, zerwane: {h['dropped']}, "
        f"bez dzwieku w obie strony: {h['no_two_way_audio']}",
        f"Cisza od zapowiedzi bota do muzyki/komunikatu (z nagran): {_d(s['announce_to_wait_audio_s'])}",
        f"Kontekst u konsultanta (powod+streszczenie) przy udanych: {r(s['context'])}",
        f"Dane zebrane poprawne w scenariuszu H3: {r(s['collected_data_h3'])}",
        f"Pozegnanie bez kolejkowania: {r(s['goodbye'])}",
        f"Awaria dostawcy -> kolejka: {r(s['provider_failure'])}",
    ]
    if w is not None:
        env = ", ".join(f"{k}: {_f(v, 3)}" for k, v in w["per_environment"].items())
        out.append(f"WER: {_f(w['wer'], 3)} na {w['ref_words']} slowach wzorca ({w['calls']} rozmow); wg srodowiska: {env}")
    if latency is not None:
        out.append(f"Opoznienie bot z nagran (tury): {_d(latency)}")
    return "\n".join(out)


# --------------------------------------------------------------------------- main

def load_conversations_dir(directory: str, conversation_id: str) -> tuple[dict[str, Any], int] | None:
    path = Path(directory) / f"{conversation_id}.json"
    if not path.is_file():
        return None
    raw = path.read_bytes()
    return json.loads(raw), len(raw)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Wyniki PoC ElevenLabs (tylko odczyt).")
    ap.add_argument("--db-export", required=True, help="plik JSON z poc-eval-export.sql")
    ap.add_argument("--fetch", action="store_true", help="pobierz rozmowy z ElevenLabs (GET)")
    ap.add_argument("--key-file", help="plik z linia ELEVENLABS_API_KEY=... (alternatywa dla zmiennej srodowiskowej)")
    ap.add_argument("--conversations-dir", help="katalog <conversation_id>.json zamiast sieci")
    ap.add_argument("--save-dir", help="zapisz pobrane odpowiedzi (ZAWIERAJA transkrypty; poza repozytorium!)")
    ap.add_argument("--list-usd-per-min", type=float, help="cena minuty z cennika (USD), np. 0.08")
    ap.add_argument("--usd-per-credit", type=float, help="cena kredytu z planu (USD), gdy brak cost_fiat")
    ap.add_argument("--sheet", help="wypelniony arkusz pomiarowy (CSV)")
    ap.add_argument("--reference-sets", help="reference-sets.json (zdania wzorcowe dla WER)")
    ap.add_argument("--latency-csv", help="opoznienia zmierzone z nagran (call_id,turn,gap_s)")
    ap.add_argument("--show-user-turns", action="append", default=[], metavar="ID",
                    help="WYDRUKUJ wypowiedzi klienta tej rozmowy (call_id z arkusza lub conversation_id)")
    ap.add_argument("--json-out", help="zapisz wyniki zbiorcze jako JSON (bez transkryptow)")
    args = ap.parse_args(argv)

    db_calls = parse_db_export(Path(args.db_export).read_text(encoding="utf-8"))
    sheet = read_sheet(args.sheet) if args.sheet else []

    api_key = None
    if args.fetch:
        try:
            api_key = load_api_key(key_file=args.key_file)
        except ApiError as e:
            print(f"BLAD: {e}", file=sys.stderr)
            return 2

    calls, user_turns = [], {}
    for db in db_calls:
        api = None
        cid = db["conversation_id"]
        if cid:
            try:
                loaded = (load_conversations_dir(args.conversations_dir, cid) if args.conversations_dir else None)
                if loaded is None and api_key:
                    loaded = fetch_conversation(cid, api_key)
                    if args.save_dir:
                        Path(args.save_dir).mkdir(parents=True, exist_ok=True)
                        (Path(args.save_dir) / f"{cid}.json").write_text(json.dumps(loaded[0]), encoding="utf-8")
                if loaded:
                    api = parse_conversation(*loaded)
                    user_turns[cid] = api["user_turns"]
                    user_turns[db["contact_id"]] = api["user_turns"]
            except (ApiError, ValueError) as e:
                print(f"UWAGA: {db['contact_id'][:8]}: {e}", file=sys.stderr)
        calls.append(merge_call(db, api, args.list_usd_per_min, args.usd_per_credit))

    sheet_by_contact: dict[str, dict[str, str]] = {}
    handoff_calls = None
    if sheet:
        pairs = match_sheet_to_calls(sheet, calls)
        for row, call in pairs:
            key = row.get("conversation_id") or row.get("contact_id") or call["contact_id"]
            sheet_by_contact[key] = row
            if call["api"] is not None:
                user_turns[key] = call["api"]["user_turns"]
        handoff_calls = [c for r, c in pairs if r.get("scenario_type") == "H"]
    agg = aggregate(calls, handoff_calls)

    print("== Per rozmowa (baza + ElevenLabs) ==")
    print(render_per_call(calls))
    print("\n== Wyniki zbiorcze ==")
    print(render_aggregate(agg))
    if sheet and handoff_calls is not None:
        print("(proby przekazania liczone wg arkusza: scenariusze H z dopasowana rozmowa)")

    sheet_agg = wer_result = latency = None
    if sheet:
        reference_sets = json.loads(Path(args.reference_sets).read_text(encoding="utf-8")) if args.reference_sets else {}
        sheet_agg = aggregate_sheet(sheet)
        wer_result = wer_by_call(sheet, reference_sets, user_turns) if reference_sets else None
    if args.latency_csv:
        latency = aggregate_latency_csv(args.latency_csv)
    if sheet_agg:
        print("\n== Arkusz pomiarowy (dane wpisane recznie) ==")
        print(render_sheet(sheet_agg, wer_result, latency))
    elif latency:
        print(f"\nOpoznienie bot z nagran (tury): {_d(latency)}")

    for wanted in args.show_user_turns:
        key = next((k for k, r in sheet_by_contact.items() if r.get("call_id") == wanted), wanted)
        print(f"\n== Wypowiedzi klienta: {wanted} (na zyczenie wlasciciela) ==")
        for turn in user_turns.get(key, []) or ["brak danych"]:
            print(f"- {turn}")

    if args.json_out:
        Path(args.json_out).write_text(json.dumps(
            {"aggregate": agg, "sheet": sheet_agg, "wer": wer_result, "latency_recordings": latency},
            default=str, indent=2, ensure_ascii=False), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
