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
import sys
import time
import urllib.error
import urllib.request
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

results = []


def request(method: str, path: str, body: dict | None = None, token: str | None = None, base: str | None = None):
    url = (base or BASE_URL) + path
    data = json.dumps(body).encode() if body is not None else None
    headers = {
        "Accept": "application/json",
        # Mirror the User-Agent the Android app sends (okhttp). Vercel's
        # platform rejected the default Python-urllib UA with a 404 page in
        # earlier probes, so never send it to the auth API.
        "User-Agent": "Artify/5.3.2 (Android; okhttp)",
    }
    if data:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    try:
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        with urllib.request.urlopen(req, timeout=20) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")
    except Exception as failure:  # network-level or URL-construction failure
        return None, str(failure)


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
