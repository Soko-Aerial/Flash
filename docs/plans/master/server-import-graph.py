import pathlib, re, collections, sys
sys.stdout.reconfigure(encoding="utf-8")
# Since M2b the hub is split into Gradle modules: the runtime in server/src/main and one module per server/<name>/src/main.
SUB = "src/main/kotlin/com/transfer/flash/server"
roots = [pathlib.Path("server") / SUB] + sorted(d / SUB for d in pathlib.Path("server").iterdir() if (d / SUB).is_dir())
def root_of(f):
    return next(r for r in roots if r in f.parents)
P = "com.transfer.flash.server"
def pkg_of(f):
    rel = f.parent.relative_to(root_of(f)).as_posix()
    return "(root)" if rel == "." else rel.replace("/", ".")
def split(path):
    parts = path.split("."); pk=[]; cls=None
    for p in parts:
        if cls is None and p[:1].islower(): pk.append(p)
        else: cls = cls or p
    if cls is None: return (".".join(pk[:-1]) or "(root)"), pk[-1] + "()"
    return (".".join(pk) or "(root)"), cls
def strip_comments(s):
    s = re.sub(r"/\*.*?\*/", lambda m: "\n"*m.group(0).count("\n"), s, flags=re.S)
    return re.sub(r"//[^\n]*", "", s)
edges = collections.defaultdict(lambda: collections.defaultdict(set))
lines = collections.Counter(); files = collections.Counter(); ninline = 0; kdoc_only = 0
for f in sorted(f for r in roots for f in r.rglob("*.kt")):
    raw = f.read_text(encoding="utf-8"); src = strip_comments(raw)
    me = pkg_of(f); lines[me] += raw.count("\n"); files[me] += 1
    for m in re.finditer(r"^import\s+" + re.escape(P) + r"\.([\w.]+)", src, re.M):
        t, c = split(m.group(1))
        if t != me: edges[me][t].add(c)
    for line in src.splitlines():
        if line.lstrip().startswith(("import ", "package ")): continue
        for m in re.finditer(re.escape(P) + r"\.((?:[a-z]\w*\.)*[A-Za-z]\w*)", line):
            t, c = split(m.group(1)); ninline += 1
            if t != me: edges[me][t].add(c + "*")
    kdoc_only += len(re.findall(re.escape(P) + r"\.", raw)) - len(re.findall(re.escape(P) + r"\.", src))
print("| Package | Files | Lines | Uses from (package: classes; `*` = fully-qualified in code, not imported) |"); print("|---|---|---|---|")
for me in sorted(lines):
    deps = "; ".join(f"`{t}`: {', '.join(sorted(c))}" for t, c in sorted(edges[me].items())) or "—"
    print(f"| `{me}` | {files[me]} | {lines[me]} | {deps} |")
print(f"\nTotal: {sum(files.values())} files, {sum(lines.values())} lines. {ninline} fully-qualified references in code are counted as edges; {kdoc_only} in comments/KDoc are not.")
g = {a: set(b) for a, b in edges.items()}
idx={}; low={}; st=[]; on=set(); sccs=[]; c=[0]
def sc(v):
    idx[v]=low[v]=c[0]; c[0]+=1; st.append(v); on.add(v)
    for w in sorted(g.get(v,())):
        if w not in idx: sc(w); low[v]=min(low[v],low[w])
        elif w in on: low[v]=min(low[v],idx[w])
    if low[v]==idx[v]:
        comp=[]
        while True:
            w=st.pop(); on.discard(w); comp.append(w)
            if w==v: break
        if len(comp)>1: sccs.append(sorted(comp))
for v in sorted(lines):
    if v not in idx: sc(v)
print("\nCycle groups (strongly connected packages):")
for s in sccs: print("- " + ", ".join(f"`{x}`" for x in s))
print("\nEdges that point 'down' to the HTTP/wiring layer from a store/domain package (candidates to cut in M2b):")
upper = {"(root)", "core", "admin"}
for a in sorted(g):
    for b in sorted(g[a]):
        if b in upper and a not in upper:
            print(f"- `{a}` → `{b}`: {', '.join(sorted(edges[a][b]))}")

# ---- check against the §6b.2 target table, after the M2b-0 moves named in the plan ----
module_of_pkg = {"config":"foundation","observability":"foundation","storage":"foundation","http":"foundation","security":"foundation",
  "identity":"identity","auth":"identity","invites":"identity","directory":"directory",
  "calls":"calls","relay":"messaging","mailbox":"messaging","announcements":"announcements","files":"files",
  "admin":"admin","(root)":"runtime","core":"runtime"}
# M2b-0 (2026-12-08) moved the shared contracts into the foundation packages `http` and `security` (and `config`), so no
# class needs a per-name override any more. M2b-4 moved the call classes into the package `calls`, so none is left there.
m2b0 = set()
calls_classes = set()
allowed = {"foundation":set(),"identity":{"foundation"},"directory":{"foundation","identity"},
  "calls":{"foundation","identity"},"messaging":{"foundation","identity","directory","calls"},
  "announcements":{"foundation","identity","directory"},"files":{"foundation","identity","directory"},
  "admin":{"foundation","identity","directory","calls","messaging","announcements","files"},
  "runtime":{"foundation","identity","directory","calls","messaging","announcements","files","admin"}}
viol = collections.defaultdict(set)
for a, tg in edges.items():
    ma = module_of_pkg[a]
    for b, cs in tg.items():
        for c in cs:
            cn = c.rstrip("*")
            mb = "foundation" if cn in m2b0 else ("calls" if cn in calls_classes else module_of_pkg[b])
            if mb != ma and mb not in allowed[ma]:
                viol[(a, ma, b, mb)].add(c)
print("\nEdges NOT allowed by §6b.2 even after the M2b-0 moves the plan names:")
print("| From package (module) | To package (module) | Classes |"); print("|---|---|---|")
for (a, ma, b, mb), cs in sorted(viol.items()):
    print(f"| `{a}` ({ma}) | `{b}` ({mb}) | {', '.join(sorted(cs))} |")
