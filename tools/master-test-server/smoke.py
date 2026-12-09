#!/usr/bin/env python3
"""Smoke check of the Flash master TEST deployment, run ON the server (MASTER-MULTITENANT-PLAN §12, M3-7).

Signs in to the master console on loopback as <admin> (password and authenticator from ./secrets/, written by
admin_add.py), creates each named organisation that does not exist yet, then checks through the PUBLIC tunnel URL:
each organisation's hub answers at /o/<slug>; the console and the management paths answer 404 there; a suspended
organisation answers 403 with the plan's sentence and comes back after Resume. M4: the organisation list answers through
the tunnel, every entry it returns verifies under the master's data/master-listing.pub (openssl) and points at its own /o/<slug>, an
organisation shows up only while both switches are on, and a bad parameter answers 400. The operator's switch is put
back as it was. Prints PASS/FAIL lines, never a secret.
A new organisation's setup address and code go owner-only to secrets/org-<slug>.setup.

    python3 smoke.py <admin> <slug> [<slug> ...]
"""
import base64, json, os, re, struct, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request
from admin_add import totp, private_file

HERE = os.path.dirname(os.path.abspath(__file__))
ENV = dict(l.strip().split("=", 1) for l in open(os.path.join(HERE, ".env")) if "=" in l and not l.startswith("#"))
CONSOLE = "http://127.0.0.1:%s/master/api/v1" % ENV["MASTER_ADMIN_PORT"]
PUBLIC = ENV["FLASH_MASTER_PUBLIC_URL"].rstrip("/")
failures = 0

def call(method, url, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers=dict(headers or {}, **({"Content-Type": "application/json"} if data else {})))
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read().decode(), r.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), e.headers

def check(name, ok, detail=""):
    global failures
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else "  " + detail[:300]))
    failures += 0 if ok else 1

def listing_bytes(e):
    """OrgListingEntryDto.canonicalBytes: tag, five texts, logo presence (+ value), issuedAtMs; each field length-prefixed."""
    def text(v):
        b = v.encode()
        return struct.pack(">I", len(b)) + b
    out = text("flash-org-listing-v1")
    for k in ("slug", "name", "description", "hubUrl", "rootFingerprint"):
        out += text(e[k])
    logo = e.get("logoSha256")
    out += struct.pack(">I", 1) + (b"\x01" if logo is not None else b"\x00")
    if logo is not None:
        out += text(logo)
    return out + struct.pack(">I", 8) + struct.pack(">q", e["issuedAtMs"])

def verifies(e, pub_b64):
    with tempfile.TemporaryDirectory() as d:
        pem = os.path.join(d, "pub.pem")
        with open(pem, "w") as f:
            f.write("-----BEGIN PUBLIC KEY-----\n" + pub_b64 + "\n-----END PUBLIC KEY-----\n")
        with open(os.path.join(d, "data"), "wb") as f:
            f.write(listing_bytes(e))
        with open(os.path.join(d, "sig"), "wb") as f:
            f.write(base64.b64decode(e["signature"]))
        r = subprocess.run(["openssl", "dgst", "-sha256", "-verify", pem, "-signature", os.path.join(d, "sig"), os.path.join(d, "data")],
                           capture_output=True)
        return r.returncode == 0

def check_listing(auth, orgs, slug):
    # Public material, but the file is owner-only for the container's account: read it the way the master does.
    pub = subprocess.run(["docker", "compose", "exec", "-T", "master", "cat", "/data/master-listing.pub"],
                         cwd=HERE, capture_output=True, text=True, check=True).stdout.strip()
    status, body, _ = call("GET", PUBLIC + "/api/v1/orgs?limit=50")
    check("organisation list answers through the tunnel", status == 200, "%s %s" % (status, body))
    entries = json.loads(body)["entries"] if status == 200 else []
    for e in entries:
        check("entry %s verifies under the listing key" % e["slug"], verifies(e, pub), e["slug"])
        check("entry %s points at its own hub" % e["slug"], e["hubUrl"] == PUBLIC + "/o/" + e["slug"], e["hubUrl"])
    for bad in ("limit=0", "limit=51", "cursor=%21%21", "q=" + "x" * 65):
        status, _, _ = call("GET", PUBLIC + "/api/v1/orgs?" + bad)
        check("list refuses %s with 400" % bad[:20], status == 400, str(status))
    status, _, _ = call("GET", PUBLIC + "/api/v1/orgs?q=" + urllib.parse.quote("%"))
    check("a %% query is accepted as a literal", status == 200, str(status))
    org = orgs[slug]
    was = org["listingAllowed"]
    for allowed in (True, False):
        status, body, _ = call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": allowed}, auth)
        check("operator switch %s for %s" % ("on" if allowed else "off", slug), status == 200, body)
        status, body, _ = call("GET", PUBLIC + "/api/v1/orgs/" + slug)
        expected = 200 if (allowed and org["listedByOrg"] and org["status"] == "active") else 404
        check("%s answers %d with operator %s and own switch %s" % (slug, expected, allowed, org["listedByOrg"]), status == expected, "%s %s" % (status, body[:120]))
        if status == 200:
            check("%s entry verifies" % slug, verifies(json.loads(body), pub), body[:120])
    status, body, _ = call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": was}, auth)
    check("operator switch for %s put back to %s" % (slug, was), status == 200, body)

def secret_file(name):
    return open(os.path.join(HERE, "secrets", name)).read()

def main():
    if len(sys.argv) < 3:
        print(__doc__.strip().splitlines()[-1].strip())
        return 2
    admin, slugs = sys.argv[1], sys.argv[2:]
    password = secret_file("master-admin-%s.password" % admin).strip()
    seed = re.search(r"secret: ([A-Z2-7]+)", secret_file("master-admin-%s.otpauth" % admin)).group(1)
    status, body, headers = call("POST", CONSOLE + "/session", {"username": admin, "password": password, "code": totp(seed)})
    check("console sign-in", status == 200, body)
    if status != 200:
        return 1
    cookie = headers["Set-Cookie"].split(";")[0]
    set_cookie = headers["Set-Cookie"]
    check("console cookie is __Host-, Secure, HttpOnly, SameSite=Strict",
          cookie.startswith("__Host-flash_master=") and all(f in set_cookie for f in ("Secure", "HttpOnly", "SameSite=Strict")), set_cookie.split("=")[0])
    auth = {"Cookie": cookie, "X-CSRF-Token": json.loads(body)["csrf"]}
    status, body, _ = call("GET", CONSOLE + "/orgs", headers=auth)
    orgs = {o["slug"]: o for o in json.loads(body)["orgs"]}
    for slug in slugs:
        if slug not in orgs:
            status, body, _ = call("POST", CONSOLE + "/orgs", {"displayName": "Test " + slug, "slug": slug, "maxDevices": 10}, auth)
            check("create %s" % slug, status == 201, body)
            if status != 201:
                continue
            created = json.loads(body)
            orgs[slug] = created["org"]
            setup = created.get("setup") or {}
            private_file(os.path.join(HERE, "secrets", "org-%s.setup" % slug), "%s\n%s\n" % (setup.get("address", ""), setup.get("code", "")))
        check("%s is active" % slug, orgs[slug]["status"] == "active", orgs[slug]["status"])
        status, body, _ = call("GET", PUBLIC + "/o/%s/api/v1/hub" % slug)
        check("%s hub answers through the tunnel" % slug, status == 200, "%s %s" % (status, body))
        for path in ("/o/%s/metrics" % slug, "/o/%s/health/detail" % slug, "/o/%s/admin/" % slug, "/master/", "/master/api/v1/orgs"):
            status, _, _ = call("GET", PUBLIC + path)
            check("%s is 404 through the tunnel" % path, status == 404, str(status))
    if slugs and slugs[0] in orgs:
        slug, org_id = slugs[0], orgs[slugs[0]]["orgId"]
        status, body, _ = call("POST", CONSOLE + "/orgs/%s/suspend" % org_id, {"reason": "smoke check"}, auth)
        check("suspend %s" % slug, status == 200, body)
        status, body, _ = call("GET", PUBLIC + "/o/%s/api/v1/hub" % slug)
        check("suspended %s answers 403 with the sentence" % slug, status == 403 and "This organisation is suspended." in body, "%s %s" % (status, body))
        for other in slugs[1:]:
            status, _, _ = call("GET", PUBLIC + "/o/%s/api/v1/hub" % other)
            check("%s keeps answering while %s is suspended" % (other, slug), status == 200, str(status))
        status, body, _ = call("POST", CONSOLE + "/orgs/%s/resume" % org_id, None, auth)
        check("resume %s" % slug, status == 200, body)
        ok = False
        for _ in range(30):
            status, _, _ = call("GET", PUBLIC + "/o/%s/api/v1/hub" % slug)
            if status == 200:
                ok = True
                break
            time.sleep(2)
        check("%s answers again after resume" % slug, ok, str(status))
    if slugs and slugs[-1] in orgs:
        status, body, _ = call("GET", CONSOLE + "/orgs", headers=auth)
        check_listing(auth, {o["slug"]: o for o in json.loads(body)["orgs"]}, slugs[-1])
    status, body, _ = call("GET", CONSOLE + "/audit?limit=5", headers=auth)
    check("audit chain intact", status == 200 and json.loads(body)["chainOk"] is True, body[:200])
    call("DELETE", CONSOLE + "/session", headers=auth)
    print("%d failure(s)" % failures)
    return 1 if failures else 0

if __name__ == "__main__":
    sys.exit(main())
