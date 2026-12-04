#!/usr/bin/env python3
"""Artify auth API live login check.

Exercises the production authentication endpoints end-to-end from a machine
with open egress (GitHub Actions runner). Read-only apart from creating one
pending (never-verified) signup row that expires by itself in 10 minutes.

Run manually: gh workflow run artify-api-check.yml --ref <branch>
"""

import json
from datetime import datetime
import os
import sys
import time
import urllib.error
import urllib.request

BASE_URL = os.environ.get("ARTIFY_API_BASE", "https://artify-auth-api-git-main-chawal.vercel.app/api")
RUN_TAG = os.environ.get("GITHUB_RUN_ID", str(int(time.time())))
TEST_EMAIL = f"artify-check-{RUN_TAG}@example.com"
TEST_PASSWORD = "check-password-123456"

results = []


def request(method: str, path: str, body: dict | None = None, token: str | None = None):
    url = BASE_URL + path
    data = json.dumps(body).encode() if body is not None else None
    headers = {"Accept": "application/json"}
    if data:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as response:
            return response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode("utf-8", "replace")
    except Exception as failure:  # network-level failure
        return None, str(failure)


def check(name: str, expected: str, ok: bool, detail: str) -> bool:
    results.append((name, expected, "PASS" if ok else "FAIL", detail))
    return ok


def main() -> int:
    # A. health
    status, body = request("GET", "health")
    ok = status == 200 and '"ok":true' in body
    check("health", "200 ok", ok, f"{status} {body[:80]}")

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
    registered = status == 200
    check("email register", "200 (code email sent)", registered, f"{status} {body[:120]}")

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
    print("\nARTIFY LOGIN CHECK — live against " + BASE_URL)
    print("-" * (width + 34))
    for name, expected, verdict, detail in results:
        print(f"{name.ljust(width)}  expect {expected.ljust(26)} {verdict}  | {detail[:90]}")
    print("-" * (width + 34))
    failures = sum(1 for _, _, verdict, _ in results if verdict == "FAIL")
    print(f"{len(results) - failures}/{len(results)} passed")
    if failures:
        print("\nNOTE: email register 500s usually mean the Resend sender (EMAIL_FROM)")
        print("only delivers to the account owner's inbox (test sender) — see PR notes.")

    # Persist results into the repo so environments without access to Actions
    # log storage can read them via git.
    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "check-results")
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "last-run.json"), "w", encoding="utf-8") as fh:
        json.dump({
            "run_id": os.environ.get("GITHUB_RUN_ID", "local"),
            "checked_at": datetime.utcnow().isoformat(timespec="seconds") + "Z",
            "base_url": BASE_URL,
            "passed": len(results) - failures,
            "total": len(results),
            "checks": [
                {"name": name, "expected": expected, "verdict": verdict, "detail": detail[:200]}
                for name, expected, verdict, detail in results
            ],
        }, fh, indent=2)
        fh.write("\n")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
