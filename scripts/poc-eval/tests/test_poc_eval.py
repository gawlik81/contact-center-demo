"""Testy poc_eval.py na fixturach (bez sieci, bez bazy, bez prawdziwego klucza).

Uruchomienie z korzenia repozytorium:
  python3 -m unittest discover -s scripts/poc-eval/tests -v
"""
import io
import json
import sys
import tempfile
import unittest
import urllib.error
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import poc_eval as pe  # noqa: E402

FIX = HERE / "fixtures"
FAKE_KEY = "sk_test_NIGDY_NIE_POWINNO_SIE_WYDRUKOWAC"


def load_calls(list_usd=None, usd_per_credit=None):
    db = pe.parse_db_export((FIX / "db_export.json").read_text(encoding="utf-8"))
    out = []
    for d in db:
        api = None
        if d["conversation_id"]:
            raw = (FIX / f"{d['conversation_id']}.json").read_bytes()
            api = pe.parse_conversation(json.loads(raw), len(raw))
        out.append(pe.merge_call(d, api, list_usd, usd_per_credit))
    return out


class ApiKeyTest(unittest.TestCase):
    def test_env_has_priority_over_file(self):
        with tempfile.NamedTemporaryFile("w", suffix=".env", delete=False) as f:
            f.write("ELEVENLABS_API_KEY=z_pliku\n")
        self.assertEqual("z_env", pe.load_api_key({"ELEVENLABS_API_KEY": " z_env "}, f.name))

    def test_reads_export_and_quotes_from_file(self):
        with tempfile.NamedTemporaryFile("w", suffix=".env", delete=False) as f:
            f.write("ELEVENLABS_POC_ENABLED=true\nexport ELEVENLABS_API_KEY='abc123'\nELEVENLABS_AGENT_ID=x\n")
        self.assertEqual("abc123", pe.load_api_key({}, f.name))

    def test_missing_key_fails_without_leaking(self):
        with self.assertRaises(pe.ApiError):
            pe.load_api_key({}, None)
        with self.assertRaises(pe.ApiError) as ctx:
            pe.load_api_key({}, "/nie/ma/takiego/pliku")
        self.assertNotIn("/nie/ma", str(ctx.exception).replace("pliku z kluczem", ""))


class FetchTest(unittest.TestCase):
    def test_only_get_to_conversation_endpoint_with_key_header(self):
        captured = {}

        def opener(request, timeout):
            captured["req"] = request
            return io.BytesIO(b'{"status": "done"}')

        data, size = pe.fetch_conversation("conv_abc123", FAKE_KEY, opener)
        req = captured["req"]
        self.assertEqual("GET", req.get_method())
        self.assertEqual("https://api.elevenlabs.io/v1/convai/conversations/conv_abc123", req.full_url)
        self.assertEqual(FAKE_KEY, req.get_header("Xi-api-key"))
        self.assertIsNone(req.data)
        self.assertEqual(({"status": "done"}, 18), (data, size))

    def test_rejects_conversation_id_that_could_change_the_path(self):
        for bad in ("../agents", "a/b", "abc?x=1", "", None, "ab"):
            with self.assertRaises(pe.ApiError, msg=str(bad)):
                pe.fetch_conversation(bad, FAKE_KEY, lambda *a, **k: self.fail("nie powinno isc do sieci"))

    def test_http_error_message_has_neither_key_nor_body(self):
        def opener(request, timeout):
            raise urllib.error.HTTPError(request.full_url, 401, "Unauthorized", {}, io.BytesIO(FAKE_KEY.encode()))

        with self.assertRaises(pe.ApiError) as ctx:
            pe.fetch_conversation("conv_abc123", FAKE_KEY, opener)
        self.assertIn("401", str(ctx.exception))
        self.assertNotIn(FAKE_KEY, str(ctx.exception))

    def test_network_error_and_bad_json_are_wrapped(self):
        def broken(request, timeout):
            raise urllib.error.URLError("dns")

        with self.assertRaises(pe.ApiError):
            pe.fetch_conversation("conv_abc123", FAKE_KEY, broken)
        with self.assertRaises(pe.ApiError):
            pe.fetch_conversation("conv_abc123", FAKE_KEY, lambda r, timeout: io.BytesIO(b"<html>"))


class ParsingTest(unittest.TestCase):
    def test_db_export_handles_both_postgres_timestamp_styles_and_nulls(self):
        calls = pe.parse_db_export((FIX / "db_export.json").read_text(encoding="utf-8"))
        self.assertEqual(4, len(calls))
        self.assertEqual(1.5, calls[0]["bot_to_queue_secs"])
        self.assertEqual(7.0, calls[0]["queue_to_agent_secs"])
        self.assertTrue(calls[0]["agent_answered"])
        self.assertFalse(calls[1]["agent_answered"])
        self.assertIsNone(calls[3]["duration_secs"])
        self.assertIsNone(calls[3]["conversation_id"])

    def test_empty_export_is_empty_list(self):
        self.assertEqual([], pe.parse_db_export("  \n"))
        self.assertEqual([], pe.parse_db_export("[]"))
        with self.assertRaises(ValueError):
            pe.parse_db_export('{"a": 1}')

    def test_conversation_extracts_cost_escalation_and_turn_metrics(self):
        api = pe.parse_conversation(json.loads((FIX / "conv_esc_ok.json").read_text(encoding="utf-8")), 999)
        self.assertEqual(0.12, api["cost_usd"])
        self.assertEqual(30.0, api["cost_credits"])
        self.assertEqual(0.02, api["llm_price_usd"])
        self.assertTrue(api["escalate_called"])
        self.assertEqual(30.0, api["escalate_time_secs"])
        self.assertEqual("transferred", api["escalate_status"])
        self.assertEqual(2, len(api["turn_metrics"]))
        self.assertEqual(["Poproszę konsultanta"], api["user_turns"])
        self.assertEqual(999, api["response_bytes"])

    def test_escalate_status_accepts_only_short_enum_like_values(self):
        self.assertEqual("failed", pe._escalate_status('{"status":"failed"}'))
        self.assertIsNone(pe._escalate_status('{"status":"Tekst klienta z danymi osobowymi"}'))
        self.assertIsNone(pe._escalate_status("nie json"))
        self.assertIsNone(pe._escalate_status(None))

    def test_missing_optional_sections_do_not_break_parsing(self):
        api = pe.parse_conversation({"status": "done"})
        self.assertIsNone(api["duration_secs"])
        self.assertFalse(api["escalate_called"])
        self.assertEqual([], api["turn_metrics"])
        self.assertEqual(0.0, api["free_minutes_consumed"])


class WerTest(unittest.TestCase):
    def test_identical_after_normalisation_is_zero(self):
        self.assertEqual((0, 3), pe.wer("Dzień dobry, panie!", "dzień  DOBRY panie"))

    def test_substitution_deletion_insertion(self):
        self.assertEqual((1, 4), pe.wer("a b c d", "a x c d"))
        self.assertEqual((1, 4), pe.wer("a b c d", "a b c"))
        self.assertEqual((1, 3), pe.wer("a b c", "a b c d"))

    def test_polish_diacritics_are_significant(self):
        self.assertEqual((1, 1), pe.wer("zażółć", "zazolc"))

    def test_empty_hypothesis_is_all_errors_and_empty_reference_is_safe(self):
        self.assertEqual((3, 3), pe.wer("a b c", ""))
        self.assertEqual((2, 0), pe.wer("", "a b"))

    def test_by_call_aggregates_environments_from_sheet(self):
        sheet = pe.read_sheet(str(FIX / "sheet.csv"))
        refs = json.loads((HERE.parent / "reference-sets.json").read_text(encoding="utf-8"))
        turns = {"conv_bot_end": ["Dzień dobry, dzwonię w sprawie opóźnionej przesyłki.",
                                  "Dziękuję bardzo za pomoc, do widzenia."]}
        result = pe.wer_by_call(sheet, refs, turns)
        self.assertEqual(1, result["calls"])
        self.assertIn("halas", result["per_environment"])
        # tylko 2 z 6 zdan Z1 -> reszta to usuniecia
        ref_len = len(pe.normalize_words(" ".join(refs["Z1"])))
        self.assertAlmostEqual((ref_len - 13) / ref_len, result["wer"])


class AggregateTest(unittest.TestCase):
    def test_handoff_success_needs_consultant_answer_not_just_escalation(self):
        calls = load_calls()
        self.assertTrue(calls[0]["handoff_success"])
        self.assertFalse(calls[1]["handoff_success"])      # ESCALATED, ale nikt nie odebral
        self.assertTrue(calls[1]["escalate_called"])
        agg = pe.aggregate(calls)
        self.assertEqual(2, agg["handoff"]["attempts"])
        self.assertEqual(1, agg["handoff"]["successes"])
        self.assertEqual(0.5, agg["handoff"]["rate"])
        self.assertEqual(1, agg["handoff"]["context_ok"])

    def test_context_requires_both_reason_and_summary(self):
        calls = load_calls()
        self.assertTrue(calls[0]["context_ok"])
        self.assertFalse(calls[1]["context_ok"])

    def test_redirect_lag_is_duration_minus_tool_call(self):
        calls = load_calls()
        self.assertEqual(10.0, calls[0]["redirect_lag_est_secs"])
        self.assertIsNone(calls[1]["redirect_lag_est_secs"])

    def test_explicit_handoff_calls_override_heuristic(self):
        calls = load_calls()
        agg = pe.aggregate(calls, [calls[0]])
        self.assertEqual((1, 1), (agg["handoff"]["attempts"], agg["handoff"]["successes"]))
        self.assertEqual(0, pe.aggregate([], [])["handoff"]["attempts"])
        self.assertIsNone(pe.aggregate([], [])["handoff"]["rate"])

    def test_cost_prefers_reported_usd_then_list_price_then_credits(self):
        calls = load_calls(list_usd=0.08, usd_per_credit=0.001)
        self.assertEqual(0.12, pe.usd_basis(calls[0]))               # cost_fiat
        self.assertAlmostEqual(0.02, pe.usd_basis(calls[1]))         # brak cost_fiat i llm_price -> z kredytow
        self.assertAlmostEqual(0.30, pe.usd_basis(calls[2]))
        self.assertIsNone(pe.usd_basis(load_calls()[3]))             # brak danych -> brak liczby, nie zero

    def test_list_price_uses_minutes_times_rate_plus_llm(self):
        calls = load_calls(list_usd=0.08)
        self.assertAlmostEqual(40 / 60 * 0.08 + 0.02, calls[0]["usd_list"])
        self.assertIsNone(calls[1]["usd_list"])                       # brak llm_price

    def test_cost_per_minute_is_weighted_not_mean_of_ratios(self):
        calls = load_calls()
        cost = pe.aggregate(calls)["cost"]
        self.assertEqual(2, cost["calls_with_usd"])                   # tylko rozmowy z cost_fiat
        self.assertAlmostEqual((0.12 + 0.30) / ((40 + 180) / 60), cost["usd_per_minute"])
        self.assertAlmostEqual((30 + 20 + 120) / ((40 + 29 + 180) / 60), cost["credits_per_minute"])
        self.assertEqual(1, cost["discounted_calls"])

    def test_outcomes_statuses_and_duplicates(self):
        agg = pe.aggregate(load_calls())
        self.assertEqual({"ESCALATED": 2, "COMPLETED_BY_BOT": 1, "BRAK": 1}, agg["outcomes"])
        self.assertEqual(1, agg["duplicate_callsid_contacts"])
        self.assertEqual(3, agg["transcripts"]["with_transcript"])

    def test_server_side_latency_per_key_and_sum_need_all_known_keys(self):
        lat = pe.aggregate(load_calls())["latency_server_side"]
        self.assertEqual(4, lat["per_metric"]["convai_llm_service_ttfb"]["n"])
        self.assertEqual(1, lat["per_metric"]["convai_custom"]["n"])  # nieznany klucz tez jest raportowany
        self.assertEqual(4, lat["sum_of_known_keys"]["n"])
        self.assertAlmostEqual(0.9, lat["sum_of_known_keys"]["median"])
        self.assertAlmostEqual(1.5, lat["sum_of_known_keys"]["max"])

    def test_percentile_is_nearest_rank(self):
        values = list(range(1, 21))
        self.assertEqual(19, pe.percentile(values, 95))
        self.assertEqual(1, pe.percentile(values, 1))
        self.assertIsNone(pe.percentile([], 95))
        self.assertEqual({"n": 0, "median": None, "p95": None, "max": None}, pe.describe([]))


class SheetTest(unittest.TestCase):
    def test_sheet_aggregates_manual_columns_and_skips_blanks(self):
        agg = pe.aggregate_sheet(pe.read_sheet(str(FIX / "sheet.csv")))
        self.assertEqual({"ok": 4, "n": 4}, {k: agg["intent"][k] for k in ("ok", "n")})
        self.assertEqual({"correct": 5, "total": 6}, agg["dictated"])
        self.assertEqual({"correct": 7, "total": 7, "amount_errors": 0}, agg["bot_read"])
        self.assertEqual({"attempts": 3, "ok": 2, "dropped": 0, "no_two_way_audio": 0}, agg["handoff"])
        self.assertEqual(2, agg["announce_to_wait_audio_s"]["n"])
        self.assertEqual(3.5, agg["announce_to_wait_audio_s"]["max"])
        self.assertEqual({"ok": 2, "n": 2}, {k: agg["context"][k] for k in ("ok", "n")})
        self.assertEqual({"ok": 1, "n": 1}, {k: agg["collected_data_h3"][k] for k in ("ok", "n")})
        self.assertEqual({"ok": 1, "n": 1}, {k: agg["provider_failure"][k] for k in ("ok", "n")})

    def test_dropped_or_one_way_audio_is_counted_even_if_result_is_ok(self):
        rows = [{"scenario_type": "H", "handoff_result": "OK", "audio_both_ways": "N", "dropped": "N"},
                {"scenario_type": "H", "handoff_result": "DROPPED"},
                {"scenario_type": "H", "handoff_result": "OK", "audio_both_ways": "T", "dropped": "T"}]
        h = pe.aggregate_sheet(rows)["handoff"]
        self.assertEqual((3, 2, 2, 1), (h["attempts"], h["ok"], h["dropped"], h["no_two_way_audio"]))

    def test_latency_csv_ignores_handoff_rows_and_blank_values(self):
        stats = pe.aggregate_latency_csv(str(FIX / "latency.csv"))
        self.assertEqual(3, stats["n"])
        self.assertEqual(1.1, stats["median"])
        self.assertEqual(2.0, stats["max"])


class MatchTest(unittest.TestCase):
    def test_matches_by_conversation_id_and_by_contact_id_prefix(self):
        calls = load_calls()
        rows = [{"call_id": "A", "conversation_id": "conv_esc_ok"},
                {"call_id": "B", "contact_id": "22222222"},
                {"call_id": "C", "contact_id": "2222"},            # za krotki prefiks: nie dopasowuje
                {"call_id": "D", "conversation_id": "nieznany"}]
        pairs = pe.match_sheet_to_calls(rows, calls)
        self.assertEqual([("A", "11111111"), ("B", "22222222")],
                         [(r["call_id"], c["contact_id"][:8]) for r, c in pairs])


class CliPrivacyTest(unittest.TestCase):
    def run_cli(self, *extra):
        out, err = io.StringIO(), io.StringIO()
        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(out), redirect_stderr(err):
            code = pe.main(["--db-export", str(FIX / "db_export.json"), "--conversations-dir", str(FIX),
                            "--list-usd-per-min", "0.08", "--sheet", str(FIX / "sheet.csv"),
                            "--reference-sets", str(HERE.parent / "reference-sets.json"),
                            "--latency-csv", str(FIX / "latency.csv"),
                            "--json-out", str(Path(tmp) / "o.json"), *extra])
            json_text = (Path(tmp) / "o.json").read_text(encoding="utf-8")
        return code, out.getvalue(), err.getvalue(), json_text

    def test_report_never_prints_phone_numbers_transcripts_or_summaries(self):
        code, out, err, json_text = self.run_cli()
        self.assertEqual(0, code)
        for secret in ("+48000000000", "Poproszę konsultanta", "chcę rozmawiać", "SEKRET", "CA_REDACTED",
                       "dzwonię w sprawie"):
            self.assertNotIn(secret, out + err + json_text)
        self.assertIn("Przekazanie do konsultanta", out)
        self.assertIn("WER", out)

    def test_user_turns_printed_only_on_explicit_request(self):
        _, out, _, _ = self.run_cli("--show-user-turns", "A01")
        self.assertIn("Dziękuję bardzo za pomoc, do widzenia.", out)

    def test_fetch_without_key_stops_before_any_network_call(self):
        err = io.StringIO()
        with mock.patch.dict("os.environ", {}, clear=True), redirect_stderr(err), \
                mock.patch.object(pe.urllib.request, "urlopen", side_effect=AssertionError("siec")):
            code = pe.main(["--db-export", str(FIX / "db_export.json"), "--fetch"])
        self.assertEqual(2, code)
        self.assertIn("ELEVENLABS_API_KEY", err.getvalue())

    def test_api_key_never_reaches_output_when_the_api_fails(self):
        out, err = io.StringIO(), io.StringIO()

        def failing(request, timeout):
            raise urllib.error.HTTPError(request.full_url, 500, "boom", {}, io.BytesIO(FAKE_KEY.encode()))

        with mock.patch.dict("os.environ", {"ELEVENLABS_API_KEY": FAKE_KEY}, clear=True), \
                mock.patch.object(pe.urllib.request, "urlopen", failing), redirect_stdout(out), redirect_stderr(err):
            code = pe.main(["--db-export", str(FIX / "db_export.json"), "--fetch"])
        self.assertEqual(0, code)
        self.assertNotIn(FAKE_KEY, out.getvalue() + err.getvalue())
        self.assertIn("HTTP 500", err.getvalue())


if __name__ == "__main__":
    unittest.main()
