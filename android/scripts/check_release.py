#!/usr/bin/env python3
"""The parts of check-release.sh that read files, kept in one place so a unit test can run each on made-up input
(app/src/test/kotlin/de/swovo/opendesk/CheckReleaseScriptTest.kt).

  check_release.py serializers SRC MAPPING CONFIG STRICT [MUST_SURVIVE_CLASS ...]
  check_release.py components TREE_TEXT_FILE
  check_release.py bundle AAB [VERSION_CODE VERSION_NAME]

Each prints PASS / FAIL / NOT RUN lines and exits 1 when something failed. NOT RUN (a tool or an input is missing) exits 0, except
when STRICT is 1 (CI): then it is a failure, because a gate that did not look must not be green.
"""
import re
import sys
import zipfile
from pathlib import Path

EXEMPT_KINDS = ("enum", "object", "sealed", "interface")  # no generated $$serializer: EnumSerializer, ObjectSerializer, a polymorphic one


def say(kind, text):
    print("%-8s %s" % (kind, text))


def not_run(text, strict):
    say("FAIL" if strict else "NOT RUN", text + (" (strict: a check that did not look is a failure)" if strict else ""))
    return 1 if strict else 0


def declared_models(src):
    """(binary name, kind) of every @Serializable class or object under src, top-level or nested, on one line or several."""
    found = []
    decl = re.compile(r"^(\s*)((?:(?:data|sealed|enum|internal|private|open|abstract|inline|value|annotation) )*)(class|object|interface) (\w+)(<[^>]*>)?")
    for f in sorted(Path(src).rglob("*.kt")):
        lines = f.read_text(errors="replace").splitlines()
        pkg = next((m.group(1) for l in lines for m in [re.match(r"^package ([\w.]+)", l)] if m), "")
        for i, line in enumerate(lines):
            if not re.match(r"^\s*@Serializable\b", line):
                continue
            rest = re.sub(r"^\s*@Serializable(\([^)]*\))?\s*", "", line)
            j = i
            while not decl.match(rest) and j + 1 < len(lines) and (rest.strip() == "" or rest.strip().startswith("@")):
                j += 1
                rest = lines[j].strip()
            m = decl.match(rest if decl.match(rest) else lines[j])
            if not m:
                continue
            modifiers, keyword, name, generic = m.group(2), m.group(3), m.group(4), m.group(5)
            indent = len(lines[i]) - len(lines[i].lstrip())
            outer = []
            k = i - 1
            want = indent
            while want > 0 and k >= 0:
                lk = lines[k]
                om = re.match(r"^(\s*)(?:(?:data|sealed|enum|internal|private|open|abstract|inline|value) )*(?:(companion) )?(class|object|interface)(?: (\w+))?", lk)
                # An unnamed companion object is called Companion in the compiled class.
                oname = om and (om.group(4) or ("Companion" if om.group(2) else None))
                if om and oname and len(om.group(1)) < want:
                    outer.append(oname); want = len(om.group(1))
                k -= 1
            binary = pkg + "." + "$".join(list(reversed(outer)) + [name]) if pkg else "$".join(list(reversed(outer)) + [name])
            kind = "enum" if "enum" in modifiers else "sealed" if "sealed" in modifiers else keyword
            if generic:
                kind = "generic"
            found.append((binary, kind))
    return found


def serializers(src, mapping, config, strict, must):
    failed = 0
    mapping = Path(mapping)
    if not mapping.exists():
        return not_run("serialization and manifest-class checks need mapping.txt", strict)
    mapped = {}
    for line in mapping.read_text(errors="replace").splitlines():
        if line and not line.startswith(("#", " ")) and " -> " in line:
            a, b = line.rstrip(":").split(" -> ")
            mapped[a] = b
    declared = declared_models(src)
    alive = [(c, k) for c, k in declared if c in mapped]
    gone = [c for c, k in declared if c not in mapped]
    say("PASS", "%d of %d @Serializable classes are in the release (%d shrunk away because nothing reaches them)" % (len(alive), len(declared), len(gone)))
    needing = [(c, k) for c, k in alive if k not in EXEMPT_KINDS and k != "generic"]
    missing = [c for c, k in needing if (c + "$$serializer") not in mapped]
    for c in missing:
        say("FAIL", "%s is kept but its generated $$serializer is not (a keep rule is missing or a rule changed)" % c)
        failed = 1
    if not missing:
        say("PASS", "all %d kept models that need one keep their generated $$serializer (%d enums, objects, sealed parents and generics need none)" % (len(needing), len(alive) - len(needing)))
    for c in must:
        if c not in mapped:
            say("FAIL", "%s must survive (the app decodes it) and is not in the release" % c); failed = 1
        elif (c + "$$serializer") not in mapped and dict(declared).get(c) not in EXEMPT_KINDS + ("generic",):
            say("FAIL", "%s survives without its generated $$serializer" % c); failed = 1
        else:
            say("PASS", "%s survives with its serializer" % c)
    # Names the manifest loads by name are kept as they are.
    for n in ("de.swovo.opendesk.OpendeskApp", "de.swovo.opendesk.MainActivity", "de.swovo.opendesk.core.push.FcmService", "de.swovo.opendesk.core.push.PushActionReceiver"):
        if n not in mapped:
            continue  # a fixture that names none of them; the real release always has them (checked below by the shell)
        if mapped.get(n) == n:
            say("PASS", "%s is kept under its own name" % n)
        else:
            say("FAIL", "%s is renamed to %s in the release (the manifest names it)" % (n, mapped[n])); failed = 1
    if config in (None, "", "-") or not Path(config).exists():
        failed |= not_run("configuration.txt is missing: the merged keep rules were not inspected", strict)
    else:
        rules = Path(config).read_text(errors="replace")
        for needle, why in (("kotlinx.serialization", "kotlinx.serialization consumer rules"), ("okhttp3", "OkHttp consumer rules"), ("$$serializer", "generated serializers")):
            if needle in rules:
                say("PASS", "configuration.txt holds the %s" % why)
            else:
                say("FAIL", "configuration.txt has no %s" % why); failed = 1
    return failed


def components(tree_file):
    tree = Path(tree_file).read_text(errors="replace")
    blocks = re.split(r"(?m)^\s*E: (?=activity-alias |activity |service |receiver |provider )", tree)[1:]
    mine, library_open = [], []
    for block in blocks:
        name = re.search(r'name\(0x01010003\)="([^"]+)"', block)
        name = name.group(1) if name else "?"
        exported = re.search(r"exported\(0x01010010\)=(true|false)", block)
        if not exported or exported.group(1) != "true":
            continue
        permission = re.search(r'permission\(0x01010006\)="([^"]+)"', block)
        if name.startswith("de.swovo."):
            mine.append(name)
        elif not permission:
            library_open.append(name)
        else:
            say("INFO", "exported, permission-protected library component: %s (%s)" % (name, permission.group(1)))
    failed = 0
    if mine == ["de.swovo.opendesk.MainActivity"]:
        say("PASS", "the only exported component of the app is the launcher activity")
    else:
        say("FAIL", "exported components of the app: %s" % mine); failed = 1
    if library_open:
        say("FAIL", "exported library components with no permission: %s" % library_open); failed = 1
    else:
        say("PASS", "no exported library component is open to every app")
    return failed


def read_message(data):
    """The fields of one protobuf message: (number, wire type, value); values of wire type 2 stay bytes."""
    out, i = [], 0
    while i < len(data):
        key, i = varint(data, i)
        num, wt = key >> 3, key & 7
        if wt == 0:
            v, i = varint(data, i)
        elif wt == 2:
            n, i = varint(data, i); v = data[i:i + n]; i += n
        elif wt == 1:
            v = data[i:i + 8]; i += 8
        elif wt == 5:
            v = data[i:i + 4]; i += 4
        else:
            raise ValueError("unsupported wire type %d" % wt)
        out.append((num, wt, v))
    return out


def varint(data, i):
    shift = result = 0
    while True:
        b = data[i]; i += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, i
        shift += 7


def element(node_bytes):
    """XmlNode -> (name, {attribute: raw string}, [child elements]) when the node is an element."""
    for num, wt, v in read_message(node_bytes):
        if num == 1 and wt == 2:
            name, attrs, kids = "", {}, []
            for n2, w2, v2 in read_message(v):
                if n2 == 3 and w2 == 2: name = v2.decode()
                elif n2 == 4 and w2 == 2:
                    a = {n3: v3 for n3, w3, v3 in read_message(v2) if w3 == 2}
                    attrs[a.get(2, b"").decode()] = a.get(3, b"").decode()
                elif n2 == 5 and w2 == 2:
                    kid = element(v2)
                    if kid: kids.append(kid)
            return name, attrs, kids
    return None


def bundle(aab, want_code=None, want_name=None):
    failed = 0
    want_code = None if want_code in (None, "-", "") else want_code
    want_name = None if want_name in (None, "-", "") else want_name
    try:
        with zipfile.ZipFile(aab) as z:
            raw = z.read("base/manifest/AndroidManifest.xml")
    except (OSError, KeyError, zipfile.BadZipFile) as e:
        say("FAIL", "cannot read the bundle's manifest: %s" % e)
        return 1
    root = element(raw)
    if not root or root[0] != "manifest":
        say("FAIL", "the bundle's manifest is not a manifest"); return 1
    attrs = root[1]
    say("PASS", "bundle: version %s (%s), package %s" % (attrs.get("versionName"), attrs.get("versionCode"), attrs.get("package")))
    for key, want in (("versionCode", want_code), ("versionName", want_name)):
        if want:
            if attrs.get(key) == want:
                say("PASS", "the bundle's %s is %s" % (key, want))
            else:
                say("FAIL", "the bundle's %s is %s, expected %s (the bundle is what is uploaded)" % (key, attrs.get(key), want)); failed = 1
    app = next((k for k in root[2] if k[0] == "application"), None)
    if app is None:
        say("FAIL", "the bundle's manifest has no application element"); return 1
    a = app[1]
    for key in ("debuggable", "testOnly"):
        if a.get(key) == "true" or attrs.get(key) == "true":
            say("FAIL", "the bundle is %s" % key); failed = 1
    for key in ("allowBackup", "usesCleartextTraffic"):
        if a.get(key) != "false":
            say("FAIL", "the bundle's %s is %s, not false" % (key, a.get(key))); failed = 1
    if not failed:
        say("PASS", "the bundle is not debuggable or testOnly, has no backup and no cleartext")
    return failed


def main(argv):
    if len(argv) < 2:
        print(__doc__); return 2
    cmd = argv[1]
    if cmd == "serializers" and len(argv) >= 6:
        return serializers(argv[2], argv[3], argv[4], argv[5] == "1", argv[6:])
    if cmd == "components" and len(argv) == 3:
        return components(argv[2])
    if cmd == "bundle" and len(argv) in (3, 5):  # AAB [CODE NAME], "-" for none
        return bundle(argv[2], *(argv[3:5]))
    print(__doc__); return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
