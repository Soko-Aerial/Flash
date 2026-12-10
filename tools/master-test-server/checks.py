#!/usr/bin/env python3
"""Server-only M8 checks of the Flash master TEST deployment, run ON the server after smoke.py (MASTER-MULTITENANT-PLAN §12).

They need no device and no person, and each puts back what it changed:
  LOGO-02  a JPEG photo with GPS data in EXIF (fixtures/logo-with-gps.jpg) is taken; the stored logo is a 256 px PNG with no
           metadata chunk and no EXIF bytes.
  LOGO-03  a GIF, an image over 1 MB and an 8000 px image are each refused with its own sentence.
  MTEN-08  <failing> loses its database: its connections are ended (the pool must reconnect by itself); then its role may not
           log in and the operator restarts it, so its hub cannot start: only <failing> answers 503 with the sentence and the
           others keep working; with the login given back, Restart recovers it. The login is given back whatever happens.

    python3 checks.py <admin> <failing-slug> <simple-slug>

<admin> is a master administrator made by admin-add.sh; <simple-slug> is an organisation whose first admin smoke.py made
(its email and password are in secrets/). Prints PASS/FAIL lines, never a secret.
"""
import json, os, re, struct, subprocess, sys, time, zlib
import smoke
from smoke import call, check, multipart, png, secret_file, CONSOLE, PUBLIC, HERE
from admin_add import totp

PG = ["docker", "exec", "flash-master-postgres-1", "psql", "-U", "postgres", "-d", "postgres", "-v", "ON_ERROR_STOP=1", "-Atc"]

def sql(statement):
    return subprocess.run(PG + [statement], check=True, capture_output=True, text=True).stdout.strip()

def chunks(data):
    """The chunk types of a PNG."""
    out, i = [], 8
    while i < len(data):
        n = struct.unpack(">I", data[i:i + 4])[0]
        out.append(data[i + 4:i + 8].decode("latin-1"))
        i += 12 + n
    return out

def png_stream(width, height, rows):
    """A PNG whose IDAT is compressed row by row, so a huge image costs no memory here."""
    c = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    z = zlib.compressobj(9)
    idat = b"".join(z.compress(b"\x00" + rows(y)) for y in range(height)) + z.flush()
    return b"\x89PNG\r\n\x1a\n" + c(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) + c(b"IDAT", idat) + c(b"IEND", b"")

GIF = b"GIF89a\x01\x00\x01\x00\x80\x00\x00\x00\x00\x00\xff\xff\xff!\xf9\x04\x01\x00\x00\x00\x00,\x00\x00\x00\x00\x01\x00\x01\x00\x00\x02\x02D\x01\x00;"

def check_logos(slug):
    api = PUBLIC + "/o/%s/console/api/v1" % slug
    email = open(os.path.join(HERE, "secrets", "org-%s-admin.email" % slug)).read().strip()
    password = open(os.path.join(HERE, "secrets", "org-%s-admin.password" % slug)).read().strip()
    status, body, headers = call("POST", api + "/login", {"email": email, "password": password})
    check("%s admin signs in" % slug, status == 200, "%s %s" % (status, body[:200]))
    if status != 200:
        return
    sess = {"Cookie": headers["Set-Cookie"].split(";")[0], "X-CSRF-Token": json.loads(body)["csrfToken"]}
    had_logo = call("GET", api + "/org/logo", headers=sess)[0] == 200
    try:
        photo = open(os.path.join(HERE, "fixtures", "logo-with-gps.jpg"), "rb").read()
        check("the fixture photo carries EXIF GPS data", b"Exif\x00\x00" in photo and b"\x88\x25" in photo)
        form, kind = multipart("logo", "photo.jpg", photo, "image/jpeg")
        status, body, _ = call("PUT", api + "/org/logo", headers=sess, raw=form, content_type=kind)
        check("LOGO-02 a JPEG photo with GPS data is taken", status == 200, "%s %s" % (status, body[:200]))
        status, stored, _ = call("GET", api + "/org/logo", headers=sess)
        ok = status == 200 and isinstance(stored, bytes)
        check("LOGO-02 the stored logo is a 256 px PNG", ok and struct.unpack(">II", stored[16:24]) == (256, 256), str(status))
        if ok:
            kinds = chunks(stored)
            check("LOGO-02 the stored PNG has no metadata chunk (%s)" % ",".join(sorted(set(kinds))),
                  not set(kinds) & {"eXIf", "tEXt", "iTXt", "zTXt", "tIME"}, ",".join(kinds))
            check("LOGO-02 the stored PNG holds no EXIF bytes", b"Exif" not in stored)
        refusals = [
            ("a GIF", "logo.gif", GIF, "image/gif", "Use a PNG or JPEG image."),
            ("an image over 1 MB", "big.png", png_stream(700, 700, lambda y: os.urandom(2100)), "image/png", "This image is larger than 1 MB."),
            ("an 8000 px image", "wide.png", png_stream(8000, 8000, lambda y: bytes(24000)), "image/png", "This image is larger than 4096 × 4096 pixels."),
        ]
        for what, name, data, kind_, sentence in refusals:
            form, kind = multipart("logo", name, data, kind_)
            status, body, _ = call("PUT", api + "/org/logo", headers=sess, raw=form, content_type=kind)
            check("LOGO-03 %s (%d bytes) is refused with its sentence" % (what, len(data)), 400 <= status < 500 and sentence in body, "%s %s" % (status, body[:200]))
    finally:
        if not had_logo:
            status, body, _ = call("DELETE", api + "/org/logo", headers=sess)
            check("the logo is removed again (there was none before)", status in (200, 404), "%s %s" % (status, body[:120]))
        call("POST", api + "/logout", {}, sess)

def answers(slug, path="/api/v1/hub"):
    return call("GET", PUBLIC + "/o/%s%s" % (slug, path))

def eventually(fn, seconds=60):
    end = time.time() + seconds
    while True:
        result = fn()
        if result or time.time() > end:
            return result
        time.sleep(2)

def check_database_loss(auth, orgs, slug):
    org = orgs[slug]
    others = [s for s, o in orgs.items() if s != slug and o["status"] == "active"]
    role = "flash_org_%d" % org["orgId"]
    dbname = role
    poll = "/api/v1/org-join-requests/no-such-request"
    check("MTEN-08 %s answers before" % slug, answers(slug)[0] == 200)
    # 1. Its connections end: the pool reconnects by itself.
    ended = sql("SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE datname = '%s'" % dbname)
    status = eventually(lambda: answers(slug, poll)[0] == 404, 30)
    check("MTEN-08 after %s of its connections were ended, %s reads its database again by itself" % (ended, slug), status)
    try:
        # 2. Its role may not log in, its connections end, and the operator restarts it: its hub cannot start.
        sql("ALTER ROLE %s NOLOGIN" % role)
        sql("SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE datname = '%s'" % dbname)
        status, body, _ = call("POST", CONSOLE + "/orgs/%s/restart" % org["orgId"], {}, auth)
        check("MTEN-08 Restart reports that %s isn't running (409, the plan's sentence)" % slug,
              status == 409 and "isn't running" in body, "%s %s" % (status, body[:200]))
        status, body, _ = answers(slug)
        check("MTEN-08 %s answers 503 with the sentence" % slug, status == 503 and "This organisation is temporarily unavailable." in body, "%s %s" % (status, body[:200]))
        for other in others:
            check("MTEN-08 %s keeps answering" % other, answers(other)[0] == 200 and answers(other, poll)[0] == 404)
    finally:
        sql("ALTER ROLE %s LOGIN" % role)
        check("MTEN-08 %s may log in again" % role, sql("SELECT rolcanlogin FROM pg_roles WHERE rolname = '%s'" % role) == "t")
    status, body, _ = call("POST", CONSOLE + "/orgs/%s/restart" % org["orgId"], {}, auth)
    check("MTEN-08 Restart recovers %s" % slug, status == 200, "%s %s" % (status, body[:200]))
    check("MTEN-08 %s answers again" % slug, eventually(lambda: answers(slug)[0] == 200 and answers(slug, poll)[0] == 404))

def main():
    if len(sys.argv) != 4:
        print("usage: python3 checks.py <admin> <failing-slug> <simple-slug>")
        return 2
    admin, failing, simple = sys.argv[1:]
    password = secret_file("master-admin-%s.password" % admin).strip()
    seed = re.search(r"secret: ([A-Z2-7]+)", secret_file("master-admin-%s.otpauth" % admin)).group(1)
    status, body, headers = call("POST", CONSOLE + "/session", {"username": admin, "password": password, "code": totp(seed)})
    check("console sign-in", status == 200, body)
    if status != 200:
        return 1
    auth = {"Cookie": headers["Set-Cookie"].split(";")[0], "X-CSRF-Token": json.loads(body)["csrf"]}
    try:
        orgs = {o["slug"]: o for o in json.loads(call("GET", CONSOLE + "/orgs", headers=auth)[1])["orgs"]}
        check_logos(simple)
        check_database_loss(auth, orgs, failing)
        status, body, _ = call("GET", CONSOLE + "/audit?limit=5", headers=auth)
        check("audit chain intact", status == 200 and json.loads(body)["chainOk"] is True, body[:200])
    finally:
        call("DELETE", CONSOLE + "/session", headers=auth)
    print("%d failure(s)" % smoke.failures)
    return 1 if smoke.failures else 0

if __name__ == "__main__":
    sys.exit(main())
