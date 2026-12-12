#!/usr/bin/env python3
"""Join-request checks (OJR-02/03/05/07/08 and the first half of OJR-04) on the Flash master TEST deployment, run ON the
server (MASTER-MULTITENANT-PLAN §9.2, M5; M8 test-server pass).

Requests go to the front door on loopback, which trusts loopback as a proxy, each simulated device with its own
X-Forwarded-For (10.x.y.z, new each run): from the tunnel every request would share the server's one address and its 5 creates
an hour. The organisation's admin acts through the tunnel. Both listing switches (the operator's and the organisation's) are
turned on for the run and put back; every request the script made that still waits is withdrawn at the end.

    python3 join_checks.py <admin> <slug>      (<slug>'s first admin was made by smoke.py; its credentials are in secrets/)

Not covered (need an enrolled device or aged rows): OJR-03's "already a member", OJR-04's enrolment, OJR-06.
"""
import base64, json, os, re, struct, subprocess, sys, tempfile, time
import smoke
from smoke import call, check, secret_file, join_proof, CONSOLE, PUBLIC, ENV
from admin_add import totp

FRONT = "http://127.0.0.1:%s" % ENV["MASTER_PORT"]
made = []          # (requestId, pollToken, xff) of every request this run created
_address = [0]
_net = os.urandom(2)

def address():
    """A new simulated client address in 10.x.y.0/16, a new x.y each run: a limiter remembers an address for an hour."""
    _address[0] += 1
    n = _address[0]
    return "10.%d.%d.%d" % (_net[0], (_net[1] + n // 250) % 256, n % 250 + 1)

class Device:
    """A device id and a P-256 key (openssl), able to sign create bodies."""
    def __init__(self, tmp, device_id=None):
        self.tmp = tmp
        self.id = device_id or "jc-" + os.urandom(6).hex()
        self.new_key()

    def new_key(self):
        self.key = os.path.join(self.tmp, os.urandom(4).hex() + ".pem")
        subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", self.key], check=True, capture_output=True)
        der = subprocess.run(["openssl", "ec", "-in", self.key, "-pubout", "-outform", "DER"], check=True, capture_output=True).stdout
        self.spki = base64.b64encode(der).decode()

    def body(self, server_id, note="", created_at_ms=None, signed_server_id=None, signed_note=None):
        now = created_at_ms if created_at_ms is not None else int(time.time() * 1000)
        data = os.path.join(self.tmp, "data")
        with open(data, "wb") as f:
            f.write(join_proof(self.id, self.spki, signed_server_id or server_id, "Join check", note if signed_note is None else signed_note, now))
        sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", self.key, data], check=True, capture_output=True).stdout
        return {"deviceId": self.id, "subjectPublicKey": self.spki, "displayName": "Join check", "note": note, "createdAtMs": now,
                "proof": base64.b64encode(sig).decode()}

def create(slug, body, xff=None):
    xff = xff or address()
    status, text, headers = call("POST", FRONT + "/o/%s/api/v1/org-join-requests" % slug, body, {"X-Forwarded-For": xff})
    if status in (200, 201):
        r = json.loads(text)
        made.append((r["requestId"], r["pollToken"], xff))
    return status, text, headers

def poll(slug, request_id, token, method="GET", xff="203.0.113.250"):
    return call(method, FRONT + "/o/%s/api/v1/org-join-requests/%s" % (slug, request_id), None,
                {"X-Flash-Poll-Token": token, "X-Forwarded-For": xff})

def waiting_count(admin_api, sess):
    """The console overview's count of requests waiting to join."""
    status, body, _ = call("GET", admin_api + "/overview", headers=sess)
    return (json.loads(body)["waitingToJoin"] if status == 200 else -1), status

def main():
    if len(sys.argv) != 3:
        print("usage: python3 join_checks.py <admin> <slug>")
        return 2
    admin, slug = sys.argv[1:]
    password = secret_file("master-admin-%s.password" % admin).strip()
    seed = re.search(r"secret: ([A-Z2-7]+)", secret_file("master-admin-%s.otpauth" % admin)).group(1)
    status, body, headers = call("POST", CONSOLE + "/session", {"username": admin, "password": password, "code": totp(seed)})
    check("console sign-in", status == 200, body)
    if status != 200:
        return 1
    auth = {"Cookie": headers["Set-Cookie"].split(";")[0], "X-CSRF-Token": json.loads(body)["csrf"]}
    org = {o["slug"]: o for o in json.loads(call("GET", CONSOLE + "/orgs", headers=auth)[1])["orgs"]}[slug]
    admin_api = PUBLIC + "/o/%s/console/api/v1" % slug
    email = open(os.path.join(smoke.HERE, "secrets", "org-%s-admin.email" % slug)).read().strip()
    org_password = open(os.path.join(smoke.HERE, "secrets", "org-%s-admin.password" % slug)).read().strip()
    status, body, headers = call("POST", admin_api + "/login", {"email": email, "password": org_password})
    check("%s admin signs in" % slug, status == 200, "%s %s" % (status, body[:200]))
    if status != 200:
        return 1
    sess = {"Cookie": headers["Set-Cookie"].split(";")[0], "X-CSRF-Token": json.loads(body)["csrfToken"]}
    server_id = json.loads(call("GET", PUBLIC + "/o/%s/api/v1/hub" % slug)[1])["serverId"]
    was = org["listingAllowed"]
    listed_was = json.loads(call("GET", admin_api + "/org/listing", headers=sess)[1])["listedByOrg"]
    call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": True}, auth)
    tmp = tempfile.mkdtemp()
    try:
        s, t, _ = call("PUT", admin_api + "/org/listing", {"listed": True}, sess)
        check("%s's admin lists the organisation for the run" % slug, s == 200, "%s %s" % (s, t[:160]))

        # OJR-02: four bad creates, nothing stored.
        before, _ = waiting_count(admin_api, sess)
        d = Device(tmp)
        for what, b, field in [
            ("a note changed after signing", d.body(server_id, note="changed", signed_note="original"), "proof"),
            ("a body signed for another hub", d.body(server_id, signed_server_id="another-hub"), "proof"),
            ("a body 6 minutes old", d.body(server_id, created_at_ms=int(time.time() * 1000) - 6 * 60 * 1000), "createdAtMs"),
        ]:
            status, text, _ = create(slug, b)
            check("OJR-02 %s answers 400 naming %s" % (what, field), status == 400 and "ERR_BAD_REQUEST" in text and field in text, "%s %s" % (status, text[:160]))
        e = Device(tmp)
        same = e.body(server_id)
        first = create(slug, same)
        again = create(slug, same)
        check("OJR-02 the same body twice: the first is taken, the second answers 400 naming proof or createdAtMs",
              first[0] == 201 and again[0] == 400 and ("proof" in again[1] or "createdAtMs" in again[1]), "%s / %s %s" % (first[0], again[0], again[1][:160]))
        after, _ = waiting_count(admin_api, sess)
        check("OJR-02 only the good request was stored (%d -> %d waiting)" % (before, after), after == before + 1, "%d -> %d" % (before, after))

        # OJR-03: same key twice keeps the request and replaces the token; another key is refused.
        f = Device(tmp)
        s1, t1, _ = create(slug, f.body(server_id))
        s2, t2, _ = create(slug, f.body(server_id))
        r1, r2 = (json.loads(t1) if s1 in (200, 201) else {}), (json.loads(t2) if s2 in (200, 201) else {})
        check("OJR-03 asking again with the same key keeps the request id with a new token",
              r1.get("requestId") and r1.get("requestId") == r2.get("requestId") and r1.get("pollToken") != r2.get("pollToken"), "%s %s / %s %s" % (s1, t1[:80], s2, t2[:80]))
        if r1:
            check("OJR-03 the old token no longer reads the request (404)", poll(slug, r1["requestId"], r1["pollToken"])[0] == 404)
            check("OJR-03 the new token does", poll(slug, r2["requestId"], r2["pollToken"])[0] == 200)
        f.new_key()
        s3, t3, _ = create(slug, f.body(server_id))
        check("OJR-03 the same device with another key: 409 with the sentence", s3 == 409 and "A request from this device is already waiting." in t3, "%s %s" % (s3, t3[:160]))

        # OJR-04, first half: accept, then the poll carries an enrol token.
        g = Device(tmp)
        s, t, _ = create(slug, g.body(server_id))
        if check_ok("OJR-04 a request to accept is taken", s == 201, "%s %s" % (s, t[:160])):
            r = json.loads(t)
            s, t, _ = call("POST", admin_api + "/org-join-requests/%s/accept" % r["requestId"], {}, sess)
            check("OJR-04 the admin accepts it", s == 200, "%s %s" % (s, t[:160]))
            s, t, _ = poll(slug, r["requestId"], r["pollToken"])
            st = json.loads(t) if s == 200 else {}
            check("OJR-04 the poll shows accepted with an enrolToken", st.get("status") == "accepted" and st.get("enrolToken"), "%s %s" % (s, t[:60]))

        # OJR-05: reject with a messy reason; the device may ask again.
        h = Device(tmp)
        s, t, _ = create(slug, h.body(server_id))
        if check_ok("OJR-05 a request to reject is taken", s == 201, "%s %s" % (s, t[:160])):
            r = json.loads(t)
            s, t, _ = call("POST", admin_api + "/org-join-requests/%s/reject" % r["requestId"], {"reason": "  Not this week.\n  Please ask again later.  "}, sess)
            check("OJR-05 the admin rejects it with a reason", s == 200, "%s %s" % (s, t[:160]))
            s, t, _ = poll(slug, r["requestId"], r["pollToken"])
            st = json.loads(t) if s == 200 else {}
            check("OJR-05 the poll shows rejected with the cleaned one-line reason",
                  st.get("status") == "rejected" and st.get("rejectReason") == "Not this week. Please ask again later.", "%s %s" % (s, t[:200]))
            s, t, _ = create(slug, h.body(server_id))
            check("OJR-05 the device may ask again", s == 201 and json.loads(t)["requestId"] != r["requestId"], "%s %s" % (s, t[:160]))

        # OJR-08 (owed part): a waiting request still polls and withdraws after the listing is turned off.
        k = Device(tmp)
        s, t, _ = create(slug, k.body(server_id))
        if check_ok("OJR-08 a request is waiting", s == 201, "%s %s" % (s, t[:160])):
            r = json.loads(t)
            call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": False}, auth)
            s, _, _ = create(slug, Device(tmp).body(server_id))
            check("OJR-08 with the listing off a new create answers 404", s == 404, str(s))
            s, t, _ = poll(slug, r["requestId"], r["pollToken"])
            check("OJR-08 the waiting request still polls (pending)", s == 200 and json.loads(t)["status"] == "pending", "%s %s" % (s, t[:120]))
            s, _, _ = poll(slug, r["requestId"], r["pollToken"], "DELETE")
            check("OJR-08 and can still be withdrawn (204)", s == 204, str(s))
            call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": True}, auth)

        # OJR-07: rate limits.
        one = address()
        answers = [create(slug, Device(tmp).body(server_id), xff=one) for _ in range(6)]
        check("OJR-07 6 creates from one address: the first 5 are taken, the 6th answers 429 with Retry-After",
              [a[0] for a in answers[:5]] == [201] * 5 and answers[5][0] == 429 and answers[5][2].get("Retry-After"), str([a[0] for a in answers]))
        dev = Device(tmp)
        answers = [create(slug, dev.body(server_id)) for _ in range(4)]
        check("OJR-07 4 creates from one device id: the 4th answers 429 with Retry-After",
              answers[3][0] == 429 and answers[3][2].get("Retry-After"), str([a[0] for a in answers]))
        # Polled on a request the admin has rejected: the limit also covers DELETE, so a waiting one polled 121 times could
        # not be withdrawn afterwards.
        polls = []
        s, t, _ = create(slug, Device(tmp).body(server_id))
        if check_ok("OJR-07 a request to poll is taken", s == 201, "%s %s" % (s, t[:160])):
            p = json.loads(t)
            call("POST", admin_api + "/org-join-requests/%s/reject" % p["requestId"], {}, sess)
            polls = [poll(slug, p["requestId"], p["pollToken"])[0] for _ in range(121)]
        check("OJR-07 121 polls of one request: the first 120 answer, the 121st 429",
              len(polls) == 121 and all(p == 200 for p in polls[:120]) and polls[120] == 429, str(sorted(set(polls))))
        count, _ = waiting_count(admin_api, sess)
        full = None
        for _ in range(520 - count):
            s, t, _ = create(slug, Device(tmp).body(server_id))
            if s == 429:
                full = t
                break
        check("OJR-07 a full list of 500 waiting refuses the next with the sentence",
              full is not None and "This organisation has too many waiting requests. Try again later." in full, (full or "never refused")[:160])
    finally:
        withdrawn = 0
        for request_id, token, xff in made:
            s, _, _ = poll(slug, request_id, token, "DELETE", xff="198.51.100.250")
            withdrawn += 1 if s == 204 else 0
        left, _ = waiting_count(admin_api, sess)
        print("cleanup: %d request(s) made, %d withdrawn, %d still waiting in %s" % (len(made), withdrawn, left, slug))
        call("PUT", CONSOLE + "/orgs/%s/listing" % org["orgId"], {"allowed": was}, auth)
        s, _, _ = call("PUT", admin_api + "/org/listing", {"listed": listed_was}, sess)
        check("both listing switches put back (operator %s, organisation %s)" % (was, listed_was), s == 200, str(s))
        call("POST", admin_api + "/logout", {}, sess)
        call("DELETE", CONSOLE + "/session", headers=auth)
    print("%d failure(s)" % smoke.failures)
    return 1 if smoke.failures else 0

def check_ok(name, ok, detail=""):
    if not ok:
        check(name, ok, detail)
    return ok

if __name__ == "__main__":
    sys.exit(main())
