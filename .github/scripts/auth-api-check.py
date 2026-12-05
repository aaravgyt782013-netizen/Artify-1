#!/usr/bin/env python3
"""Artify auth API live login check.

Exercises the authentication endpoints end-to-end from a machine with open
egress (GitHub Actions runner). Read-only apart from creating one pending
(never-verified) signup row that expires by itself in 10 minutes.

Tries several known deployment URLs and runs the full suite against the first
one that answers /health, then writes a results file into the repo so
environments without Actions log access can read it via git.

Run manually: gh workflow run artify-api-check.yml
"""

import json
import os
import subprocess
import sys
import time
from datetime import datetime, timezone

CANDIDATE_BASES = [
    "https://artify-auth-api-git-main-chawal.vercel.app/api",
    "https://artify-auth-api-chawal.vercel.app/api",
    "https://artify-auth-api.vercel.app/api",
]
BASE_URL = os.environ.get("ARTIFY_API_BASE", "")
RUN_TAG = os.environ.get("GITHUB_RUN_ID", str(int(time.time())))
TEST_EMAIL = f"artify-check-{RUN_TAG}@example.com"
TEST_PASSWORD = "check-password-123456"

# The app talks to the API over okhttp. Vercel's bot protection fingerprints
# the TLS/HTTP stack, not just the User-Agent string: python-urllib requests
# get a 404 platform page even when they carry a browser/app UA, while curl
# passes. Drive every request through curl to match a "normal client" TLS
# fingerprint as closely as a runner can.
APP_UA = "Artify/5.3.2 (Android; okhttp)"

results = []


def request(method: str, path: str, body: dict | None = None, token: str | None = None, base: str | None = None):
    url = (base or BASE_URL) + path
    cmd = [
        "curl", "-sS", "-m", "20", "-X", method,
        "-A", APP_UA,
        "-H", "Accept: application/json",
        "-w", "\n__HTTP__%{http_code}",
    ]
    if body is not None:
        cmd += ["-H", "Content-Type: application/json", "--data", json.dumps(body)]
    if token:
        cmd += ["-H", "Authorization: Bearer " + token]
    cmd.append(url)
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
    except Exception as failure:  # curl missing or killed
        return None, str(failure)
    out = proc.stdout
    marker = "__HTTP__"
    idx = out.rfind(marker)
    if idx == -1:
        return None, (out or proc.stderr).strip()[:400]
    status_text = out[idx + len(marker):].strip()
    body_text = out[:idx].rstrip("\n")
    try:
        return int(status_text), body_text
    except ValueError:
        return None, (out or proc.stderr).strip()[:400]


def check(name: str, expected: str, ok: bool, detail: str) -> bool:
    results.append((name, expected, "PASS" if ok else "FAIL", detail))
    return ok


def resolve_base() -> tuple[str, list[str]]:
    """Pick the first candidate that answers /health; record probe details."""
    probes = []
    for candidate in ([BASE_URL] if BASE_URL else CANDIDATE_BASES):
        status, body = request("GET", "health", base=candidate)
        probes.append(f"{candidate} -> {status} {body[:60]}")
        if status == 200 and '"ok":true' in body:
            return candidate, probes
    return "", probes


def save_results() -> None:
    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "check-results")
    os.makedirs(out_dir, exist_ok=True)
    failures = sum(1 for _, _, verdict, _ in results if verdict == "FAIL")
    with open(os.path.join(out_dir, "last-run.json"), "w", encoding="utf-8") as fh:
        json.dump({
            "run_id": os.environ.get("GITHUB_RUN_ID", "local"),
            "checked_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "base_url": BASE_URL,
            "passed": len(results) - failures,
            "total": len(results),
            "checks": [
                {"name": name, "expected": expected, "verdict": verdict, "detail": detail[:200]}
                for name, expected, verdict, detail in results
            ],
        }, fh, indent=2)
        fh.write("\n")


def main() -> int:
    global BASE_URL
    BASE_URL, probes = resolve_base()
    if BASE_URL:
        check("base url", "a candidate answers /health", True, BASE_URL)
        status, body = request("GET", "health")
        check("health", "200 ok", status == 200, f"{status} {body[:80]}")
    else:
        check("base url", "a candidate answers /health", False, " | ".join(probes))
        for probe in probes:
            check("probe", "-", False, probe)
        width = max(len(name) for name, _, _, _ in results)
        print("\nARTIFY LOGIN CHECK — no reachable base URL; aborting suite.")
        for name, expected, verdict, detail in results:
            print(f"{name.ljust(width)}  {verdict}  | {detail[:90]}")
        save_results()
        return 1

    # B. Discord sign-in start
    status, body = request("GET", "auth/discord/start")
    url = ""
    try:
        url = json.loads(body).get("authorization_url", "")
    except ValueError:
        pass
    ok = status == 200 and url.startswith("https://discord.com/oauth2/authorize") and "redirect_uri=" in url
    check("discord start", "200 + authorize URL", ok, f"{status} {url[:90]}")
    check(
        "discord callback config",
        "stable git-main redirect",
        "artify-auth-api-git-main-chawal.vercel.app" in url.replace("%2F", "/").replace("https%3A", "https:"),
        url[:140],
    )

    # C. email register (sends the Resend code email)
    status, body = request("POST", "auth/email/register", {"email": TEST_EMAIL, "password": TEST_PASSWORD})
    check("email register", "200 (code email sent)", status == 200, f"{status} {body[:120]}")

    # D. email verify with a wrong code must be rejected
    status, body = request("POST", "auth/email/verify", {"email": TEST_EMAIL, "code": "000000"})
    check("email verify (wrong code)", "400 rejected", status == 400, f"{status} {body[:100]}")

    # E. email login before verification must be rejected
    status, body = request("POST", "auth/email/login", {"email": TEST_EMAIL, "password": TEST_PASSWORD})
    check("email login (unverified)", "401 rejected", status == 401, f"{status} {body[:100]}")

    # F. /auth/me without a token
    status, body = request("GET", "auth/me")
    check("auth/me (no token)", "401", status == 401, f"{status} {body[:80]}")

    # G. profile update without a token
    status, body = request("POST", "auth/profile/update", {"display_name": "x"})
    check("profile/update (no token)", "401", status == 401, f"{status} {body[:80]}")

    # H. password change without a token
    status, body = request("POST", "auth/password/change", {"current_password": "a", "new_password": "b"})
    check("password/change (no token)", "401", status == 401, f"{status} {body[:80]}")

    # H1b. Anti-abuse: known attack-tool UA must be refused (403)
    cmd = ["curl", "-sS", "-m", "20", "-A", "sqlmap/1.8", "-w", "\n__HTTP__%{http_code}", BASE_URL + "health"]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
    out = proc.stdout
    code = out.rsplit("__HTTP__", 1)[-1].strip() if "__HTTP__" in out else "???"
    check(
        "scanner UA blocked",
        "403",
        code == "403",
        f"{code} {out[:60]}",
    )

    # H1c. Admin endpoints require the admin token (403 without one)
    status, body = request("GET", "auth/admin/audit")
    check(
        "admin audit requires token",
        "403",
        status == 403,
        f"{status} {body[:90]}",
    )
    status, body = request("POST", "auth/admin/ban", {"email": "probe@example.com"})
    check(
        "admin ban requires token",
        "403",
        status == 403,
        f"{status} {body[:90]}",
    )

    # H2. Google sign-in start (may be 503 while GOOGLE_* env vars are unset)
    status, body = request("GET", "auth/google/start")
    g_url = ""
    try:
        g_url = json.loads(body).get("authorization_url", "")
    except ValueError:
        pass
    check(
        "google start",
        "200 + accounts.google.com URL (or 503 unconfigured)",
        (status == 200 and g_url.startswith("https://accounts.google.com/o/oauth2")) or (status == 503),
        f"{status} {body[:90]}",
    )

    # I. Discord exchange with a bogus code
    status, body = request("POST", "auth/discord/exchange", {"code": "bogus-code-not-real-0000000000"})
    check("discord exchange (bad code)", "401 rejected", status == 401, f"{status} {body[:100]}")

    width = max(len(name) for name, _, _, _ in results)
    print("\nARTIFY LOGIN CHECK — live against " + (BASE_URL or "(no reachable base URL)"))
    print("-" * (width + 34))
    for name, expected, verdict, detail in results:
        print(f"{name.ljust(width)}  expect {expected.ljust(26)} {verdict}  | {detail[:90]}")
    print("-" * (width + 34))
    failures = sum(1 for _, _, verdict, _ in results if verdict == "FAIL")
    print(f"{len(results) - failures}/{len(results)} passed")
    if failures:
        print("\nNOTE: email register 500s usually mean the Resend sender (EMAIL_FROM)")
        print("only delivers to the account owner's inbox (test sender) — see PR notes.")

    save_results()
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
