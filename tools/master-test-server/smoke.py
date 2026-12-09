#!/usr/bin/env python3
"""Smoke check of the Flash master TEST deployment, run ON the server (MASTER-MULTITENANT-PLAN §12, M3-7).

Signs in to the master console on loopback as <admin> (password and authenticator from ./secrets/, written by
admin_add.py), creates each named organisation that does not exist yet, then checks through the PUBLIC tunnel URL:
each organisation's hub answers at /o/<slug>; the console and the management paths answer 404 there; a suspended
organisation answers 403 with the plan's sentence and comes back after Resume. M4: the organisation list answers through
the tunnel, every entry it returns verifies under the master's data/master-listing.pub (openssl) and points at its own /o/<slug>, an
organisation shows up only while both switches are on, and a bad parameter answers 400. The operator's switch is put
back as it was. M5: the join request routes are public on an organisation's hub (an unknown request answers 404, not 401),
refuse an Authorization header, refuse a new request while the organisation is unlisted, and, when the organisation lists
itself, take a signed request that is then polled and withdrawn (the operator's switch is put back afterwards).
M6: the last organisation gets a first admin from the master (smoke-<slug>@example.com) if it has none; the setup link
sets a password through the tunnel; the SIMPLE console signs in by email, refuses the FULL-only routes with 404, reports
waitingToJoin, and round-trips a logo; the link cannot be used twice; the master's Mail page answers and a reset link is
made. Prints PASS/FAIL lines, never a secret.
A new organisation's first-admin link, and that admin's email and password, go owner-only to secrets/org-<slug>.*.

    python3 smoke.py <admin> <slug> [<slug> ...]
"""
import base64, json, os, re, secrets, struct, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request, zlib
from admin_add import totp, private_file

HERE = os.path.dirname(os.path.abspath(__file__))
ENV = dict(l.strip().split("=", 1) for l in open(os.path.join(HERE, ".env")) if "=" in l and not l.startswith("#"))
CONSOLE = "http://127.0.0.1:%s/master/api/v1" % ENV["MASTER_ADMIN_PORT"]
PUBLIC = ENV["FLASH_MASTER_PUBLIC_URL"].rstrip("/")
failures = 0

def call(method, url, body=None, headers=None, raw=None, content_type=None):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    kind = content_type or ("application/json" if data is not None else None)
    req = urllib.request.Request(url, data=data, method=method, headers=dict(headers or {}, **({"Content-Type": kind} if kind else {})))
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            payload = r.read()
            return r.status, payload if r.headers.get_content_type() == "image/png" else payload.decode(), r.headers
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

def join_proof(deviceId, spki, serverId, name, note, created_at_ms):
    """HubAuth.orgJoinProofBytes: tag, five length-prefixed texts, then createdAtMs as a length-prefixed long."""
    def text(v):
        b = v.encode()
        return struct.pack(">I", len(b)) + b
    out = text("flash-org-join-v1")
    for v in (deviceId, spki, serverId, name, note):
        out += text(v)
    return out + struct.pack(">I", 8) + struct.pack(">q", created_at_ms)

def signed_join_request(server_id):
    """A fresh P-256 device key (openssl), and a create body signed with it."""
    with tempfile.TemporaryDirectory() as d:
        key = os.path.join(d, "key.pem")
        subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", key], check=True, capture_output=True)
        der = subprocess.run(["openssl", "ec", "-in", key, "-pubout", "-outform", "DER"], check=True, capture_output=True).stdout
        spki = base64.b64encode(der).decode()
        device_id = "smoke-" + os.urandom(6).hex()
        now = int(time.time() * 1000)
        with open(os.path.join(d, "data"), "wb") as f:
            f.write(join_proof(device_id, spki, server_id, "Smoke check", "", now))
        sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key, os.path.join(d, "data")], check=True, capture_output=True).stdout
        return {"deviceId": device_id, "subjectPublicKey": spki, "displayName": "Smoke check", "note": "", "createdAtMs": now,
                "proof": base64.b64encode(sig).decode()}

def check_join(auth, org, slug):
    base = PUBLIC + "/o/%s/api/v1/org-join-requests" % slug
    status, body, _ = call("GET", base + "/no-such-request", headers={"X-Flash-Poll-Token": "x"})
    check("join request poll is public on %s (404, not 401)" % slug, status == 404 and "ERR_NOT_FOUND" in body, "%s %s" % (status, body[:120]))
    status, body, _ = call("GET", base + "/no-such-request", headers={"Authorization": "Bearer x", "X-Flash-Poll-Token": "x"})
    check("join request refuses an Authorization header", status == 400, "%s %s" % (status, body[:120]))
    status, body, _ = call("GET", base + "/a/b")
    check("nothing deeper is public", status == 401, str(status))
    server_id = json.loads(call("GET", PUBLIC + "/o/%s/api/v1/hub" % slug)[1])["serverId"]
    was = org["listingAllowed"]
    call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": False}, auth)
    status, body, _ = call("POST", base, signed_join_request(server_id))
    check("an unlisted %s refuses a new join request with 404" % slug, status == 404, "%s %s" % (status, body[:120]))
    if org["listedByOrg"] and org["status"] == "active":
        call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": True}, auth)
        status, body, _ = call("POST", base, signed_join_request(server_id))
        check("a listed %s takes a signed join request" % slug, status == 201, "%s %s" % (status, body[:200]))
        if status == 201:
            made = json.loads(body)
            poll = {"X-Flash-Poll-Token": made["pollToken"]}
            status, body, _ = call("GET", base + "/" + made["requestId"], headers=poll)
            check("the request polls as pending", status == 200 and json.loads(body)["status"] == "pending", "%s %s" % (status, body[:120]))
            status, _, _ = call("DELETE", base + "/" + made["requestId"], headers=poll)
            check("the request is withdrawn", status == 204, str(status))
            status, body, _ = call("GET", base + "/" + made["requestId"], headers=poll)
            check("the request then reads cancelled", status == 200 and json.loads(body)["status"] == "cancelled", "%s %s" % (status, body[:120]))
    status, body, _ = call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": was}, auth)
    check("operator switch for %s put back to %s" % (slug, was), status == 200, body)

def png(side):
    """A plain teal PNG, side x side, made here so the check needs no image library."""
    rows = b"".join(b"\x00" + bytes([0, 128, 128]) * side for _ in range(side))
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", side, side, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")

def multipart(field, filename, data, kind):
    boundary = "flash" + secrets.token_hex(8)
    head = ('--%s\r\nContent-Disposition: form-data; name="%s"; filename="%s"\r\nContent-Type: %s\r\n\r\n' % (boundary, field, filename, kind)).encode()
    return head + data + ("\r\n--%s--\r\n" % boundary).encode(), "multipart/form-data; boundary=" + boundary

def check_simple(auth, org, slug):
    """M6: a first admin through the master, the setup link and email sign-in through the tunnel, and the SIMPLE rules."""
    org_id = org["orgId"]
    base = PUBLIC + "/o/%s/console" % slug
    api = base + "/api/v1"
    status, body, _ = call("GET", base + "/")
    check("%s console page is the SIMPLE profile through the tunnel" % slug, status == 200 and 'data-profile="simple"' in body, "%s %s" % (status, body[:120]))
    status, body, _ = call("GET", CONSOLE + "/orgs/%s" % org_id, headers=auth)
    detail = json.loads(body) if status == 200 else {}
    email_file = os.path.join(HERE, "secrets", "org-%s-admin.email" % slug)
    password_file = os.path.join(HERE, "secrets", "org-%s-admin.password" % slug)
    if detail.get("firstAdminNeeded"):
        email = "smoke-%s@example.com" % slug
        status, body, _ = call("POST", CONSOLE + "/orgs/%s/first-admin" % org_id, {"email": email}, auth)
        check("master adds %s's first admin" % slug, status == 200 and json.loads(body).get("link"), "%s %s" % (status, body[:200]))
        if status != 200:
            return
        link = json.loads(body)["link"]
        check("the setup link is a console link with a token in the fragment", link["link"].startswith(base + "/#/setup/"), link["link"][:60])
        token = link["link"].rsplit("/", 1)[1]
        password = secrets.token_urlsafe(18)
        status, body, headers = call("POST", api + "/setup/complete-link", {"token": token, "newPassword": password})
        check("the setup link sets the password through the tunnel", status == 200 and json.loads(body).get("firstAdmin") is True, "%s %s" % (status, body[:200]))
        if status != 200:
            return
        private_file(email_file, email + "\n")
        private_file(password_file, password + "\n")
        status, body, _ = call("POST", api + "/setup/complete-link", {"token": token, "newPassword": secrets.token_urlsafe(18)})
        check("the setup link works once", status in (400, 404, 410), "%s %s" % (status, body[:200]))
    if not os.path.exists(password_file):
        check("%s admin credentials are in secrets/" % slug, False, "an admin exists that this script did not make")
        return
    email, password = open(email_file).read().strip(), open(password_file).read().strip()
    status, body, headers = call("POST", api + "/login", {"email": email, "password": password})
    check("%s admin signs in by email through the tunnel" % slug, status == 200, "%s %s" % (status, body[:200]))
    if status != 200:
        return
    cookie = headers["Set-Cookie"].split(";")[0]
    check("the console cookie is per organisation and Secure", cookie.startswith("__Secure-flash_admin_") and "Secure" in headers["Set-Cookie"], cookie.split("=")[0])
    sess = {"Cookie": cookie, "X-CSRF-Token": json.loads(body)["csrfToken"]}
    status, body, _ = call("GET", api + "/overview", headers=sess)
    check("the overview reports waitingToJoin", status == 200 and isinstance(json.loads(body).get("waitingToJoin"), int), "%s %s" % (status, body[:200]))
    for path in ("/stepup/begin", "/setup/status"):
        status, _, _ = call("POST" if path == "/stepup/begin" else "GET", api + path, {} if path == "/stepup/begin" else None, sess)
        check("SIMPLE answers 404 on %s" % path, status == 404, str(status))
    form, kind = multipart("logo", "logo.png", png(64), "image/png")
    status, body, _ = call("PUT", api + "/org/logo", headers=sess, raw=form, content_type=kind)
    check("a logo upload is taken and redrawn", status == 200 and len(json.loads(body).get("sha256") or "") == 64, "%s %s" % (status, body[:200]))
    status, body, headers = call("GET", api + "/org/logo", headers=sess)
    check("the stored logo is a 256 px PNG", status == 200 and isinstance(body, bytes) and struct.unpack(">II", body[16:24]) == (256, 256), "%s" % status)
    status, body, _ = call("GET", PUBLIC + "/api/v1/orgs/%s/logo" % slug)
    check("the front door serves the logo only while listed (404 or 200)", status in (200, 404), str(status))
    status, body, _ = call("DELETE", api + "/org/logo", headers=sess)
    check("the logo is removed", status == 200, "%s %s" % (status, body[:200]))
    status, _, _ = call("GET", api + "/org/logo", headers=sess)
    check("no logo answers 404", status == 404, str(status))
    call("POST", api + "/logout", {}, sess)
    status, body, _ = call("POST", CONSOLE + "/orgs/%s/admins/%s/reset" % (org_id, urllib.parse.quote(admin_username(auth, org_id, email))), {}, auth)
    check("the master makes a password reset link", status == 200 and "#/reset/" in (json.loads(body).get("link") or {}).get("link", ""), "%s %s" % (status, body[:200]))

def admin_username(auth, org_id, email):
    status, body, _ = call("GET", CONSOLE + "/orgs/%s" % org_id, headers=auth)
    for a in json.loads(body).get("admins") or []:
        if a.get("email") == email:
            return a["username"]
    return ""

def check_mail(auth):
    status, body, _ = call("GET", CONSOLE + "/mail", headers=auth)
    data = json.loads(body) if status == 200 else {}
    check("the master Mail page answers", status == 200 and isinstance(data.get("rows"), list), "%s %s" % (status, body[:200]))
    if status == 200 and not data.get("configured"):
        status, body, _ = call("POST", CONSOLE + "/mail/test", {"email": "smoke@example.com"}, auth)
        check("with SMTP off a test email is refused with the plan's sentence", status == 409 and "Email isn't set up." in body, "%s %s" % (status, body[:200]))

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
            email = "smoke-%s@example.com" % slug
            status, body, _ = call("POST", CONSOLE + "/orgs", {"displayName": "Test " + slug, "slug": slug, "maxDevices": 10, "adminEmail": email}, auth)
            check("create %s" % slug, status == 201, body)
            if status != 201:
                continue
            created = json.loads(body)
            orgs[slug] = created["org"]
            link = created.get("firstAdmin") or {}
            private_file(os.path.join(HERE, "secrets", "org-%s.setup" % slug), "%s\n%s\n" % (link.get("email", ""), link.get("link", "")))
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
        status, body, _ = call("GET", CONSOLE + "/orgs", headers=auth)
        check_join(auth, {o["slug"]: o for o in json.loads(body)["orgs"]}[slugs[-1]], slugs[-1])
    if slugs and slugs[-1] in orgs:
        check_simple(auth, orgs[slugs[-1]], slugs[-1])
        check_mail(auth)
    status, body, _ = call("GET", CONSOLE + "/audit?limit=5", headers=auth)
    check("audit chain intact", status == 200 and json.loads(body)["chainOk"] is True, body[:200])
    call("DELETE", CONSOLE + "/session", headers=auth)
    print("%d failure(s)" % failures)
    return 1 if failures else 0

if __name__ == "__main__":
    sys.exit(main())
