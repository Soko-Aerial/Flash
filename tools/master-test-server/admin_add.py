#!/usr/bin/env python3
"""Creates a master administrator on the TEST server without a person at the terminal (MASTER-MULTITENANT-PLAN §12).

`master-admin-add` reads from a real terminal, so this script runs it under a pseudo-terminal. It answers the password
prompts with a new random password and the code prompt with a TOTP code computed from the secret the command shows.
The password and the authenticator secret are written owner-only to ./secrets/ on this server and never printed:
the owner reads them there (or imports secrets/master-admin-<name>.otpauth into an authenticator app).

    python3 admin_add.py <username>
"""
import base64, hashlib, hmac, os, pty, re, secrets, select, signal, struct, sys, time

def totp(secret_b32, at=None):
    key = base64.b32decode(secret_b32.upper() + "=" * (-len(secret_b32) % 8))
    counter = int((time.time() if at is None else at) // 30)
    mac = hmac.new(key, struct.pack(">Q", counter), hashlib.sha1).digest()
    off = mac[-1] & 0x0F
    return "%06d" % ((struct.unpack(">I", mac[off:off + 4])[0] & 0x7FFFFFFF) % 1_000_000)

def private_file(path, text):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(text)

def main():
    if len(sys.argv) != 2:
        print(__doc__.strip().splitlines()[-1].strip())
        return 2
    user = sys.argv[1]
    here = os.path.dirname(os.path.abspath(__file__))
    os.makedirs(os.path.join(here, "secrets"), mode=0o700, exist_ok=True)
    password = secrets.token_urlsafe(24)
    cmd = ["docker", "compose", "run", "--rm", "--no-deps", "master", "master-admin-add", "--data", "/data", "--username", user]
    pid, fd = pty.fork()
    if pid == 0:
        os.chdir(here)
        os.execvp(cmd[0], cmd)
    out, secret, uri, sent_code, deadline = "", None, None, False, time.time() + 180
    timed_out = False
    while True:
        remaining = deadline - time.time()
        if remaining <= 0:
            timed_out = True
            break
        ready, _, _ = select.select([fd], [], [], remaining)
        if not ready:
            timed_out = True
            break
        try:
            chunk = os.read(fd, 4096).decode("utf-8", "replace")
        except OSError:
            break
        if not chunk:
            break
        out += chunk
        if out.rstrip().endswith("characters):") or out.rstrip().endswith("Password again:"):
            os.write(fd, (password + "\n").encode())
            out += "\n"
        m = re.search(r"secret: ([A-Z2-7]+)", out)
        if m and secret is None:
            secret = m.group(1)
            u = re.search(r"(otpauth://\S+)", out)
            uri = u.group(1) if u else None
        if secret and out.rstrip().endswith("Code from the authenticator:") and not sent_code:
            os.write(fd, (totp(secret) + "\n").encode())
            sent_code = True
            out += "\n"
    if timed_out:
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass
    _, status = os.waitpid(pid, 0)
    created = "Master administrator %s created." % user in out
    if created:
        private_file(os.path.join(here, "secrets", "master-admin-%s.password" % user), password + "\n")
        private_file(os.path.join(here, "secrets", "master-admin-%s.otpauth" % user), (uri or "") + "\nsecret: " + secret + "\n")
        print("Master administrator %s created. Password and authenticator: secrets/master-admin-%s.{password,otpauth} (owner-only)." % (user, user))
        return 0
    # Show what went wrong without the secret, the URI or the password.
    safe = [l for l in out.splitlines() if "otpauth://" not in l and "secret:" not in l and password not in l]
    print("master-admin-add did not create %s. Its output (secrets removed):" % user)
    print("\n".join(safe[-15:]))
    return 1

if __name__ == "__main__":
    sys.exit(main())
