"""Does our built jar fit these MCA jars? python -I scripts/mca_compat.py <our.jar> <mca.jar>...

1. every MCA class, method and field our classes refer to (with exact types, as the JVM looks them up)
2. every mixin hook into MCA: the method it goes into, and the call inside that method it attaches to
A hook meant for only one MCA version is expected to be missing in the others: compare the columns.
"""
import struct
import sys
import zipfile

MCA = 'net/conczin/mca/'


def parse(data):
    n = struct.unpack('>H', data[8:10])[0]
    cp, i, p = [None] * n, 1, 10
    while i < n:
        t = data[p]
        if t == 1:
            ln = struct.unpack('>H', data[p+1:p+3])[0]
            cp[i] = (1, data[p+3:p+3+ln].decode('utf-8', 'replace'))
            p += 3 + ln
        elif t in (3, 4):
            cp[i] = (t, struct.unpack('>i', data[p+1:p+5])[0]); p += 5
        elif t in (5, 6):
            cp[i] = (t, None); p += 9; i += 1
        elif t in (7, 8, 16, 19, 20):
            cp[i] = (t, struct.unpack('>H', data[p+1:p+3])[0]); p += 3
        elif t in (9, 10, 11, 12, 17, 18):
            cp[i] = (t,) + struct.unpack('>HH', data[p+1:p+5]); p += 5
        elif t == 15:
            cp[i] = (t, data[p+1], struct.unpack('>H', data[p+2:p+4])[0]); p += 4
        else:
            raise ValueError(t)
        i += 1
    u = lambda k: cp[k][1]
    cls = lambda k: u(cp[k][1]) if k else None
    nat = lambda k: (u(cp[k][1]), u(cp[k][2]))
    refs = []
    for c in cp:
        if c and c[0] in (9, 10, 11):
            refs.append(('F' if c[0] == 9 else 'M', cls(c[1])) + nat(c[2]))
    classes = [u(c[1]) for c in cp if c and c[0] == 7]
    _, this, sup, ni = struct.unpack('>HHHH', data[p:p+8]); p += 8
    ifs = [cls(x) for x in struct.unpack('>%dH' % ni, data[p:p+2*ni])]; p += 2*ni
    out = {'name': cls(this), 'super': cls(sup), 'ifs': ifs, 'refs': refs, 'classes': classes, 'ann': []}

    def value(q):
        tag = chr(data[q]); q += 1
        if tag in 'BCDFIJSZs':
            k = struct.unpack('>H', data[q:q+2])[0]; return cp[k][1], q + 2
        if tag == 'e':
            return u(struct.unpack('>H', data[q+2:q+4])[0]), q + 4
        if tag == 'c':
            return ('class', u(struct.unpack('>H', data[q:q+2])[0])), q + 2
        if tag == '@':
            return annotation(q)
        k = struct.unpack('>H', data[q:q+2])[0]; q += 2; r = []
        for _ in range(k):
            v, q = value(q); r.append(v)
        return r, q

    def annotation(q):
        t, k = struct.unpack('>HH', data[q:q+4]); q += 4; d = {'@': u(t)}
        for _ in range(k):
            nm = u(struct.unpack('>H', data[q:q+2])[0]); v, q = value(q + 2); d[nm] = v
        return d, q

    def attrs(q, sink, code=None):
        k = struct.unpack('>H', data[q:q+2])[0]; q += 2
        for _ in range(k):
            nm, ln = struct.unpack('>HI', data[q:q+6]); b = q + 6; q = b + ln
            if u(nm) in ('RuntimeInvisibleAnnotations', 'RuntimeVisibleAnnotations'):
                m = struct.unpack('>H', data[b:b+2])[0]; b += 2
                for _ in range(m):
                    a, b = annotation(b); sink.append(a)
            elif u(nm) == 'Code' and code is not None:
                cl = struct.unpack('>I', data[b+4:b+8])[0]; code.append(data[b+8:b+8+cl])
        return q

    for kind in ('fields', 'methods'):
        k = struct.unpack('>H', data[p:p+2])[0]; p += 2; members = {}
        for _ in range(k):
            _, nm, ds = struct.unpack('>HHH', data[p:p+6]); an, code = [], []
            p = attrs(p + 6, an, code)
            members[(u(nm), u(ds))] = (code[0] if code else b'', an)
        out[kind] = members
    attrs(p, out['ann'])

    def calls(code):
        """Every reference a method might use: an opcode get/put/invoke followed by a pool index (may over-count)."""
        r = set()
        for q in range(len(code) - 2):
            if 178 <= code[q] <= 185:
                k = struct.unpack('>H', code[q+1:q+3])[0]
                if k < n and cp[k] and cp[k][0] in (9, 10, 11):
                    r.add((cls(cp[k][1]),) + nat(cp[k][2]))
        return r
    out['calls'] = calls
    return out


def load(jar, prefix=''):
    z = zipfile.ZipFile(jar)
    return {c['name']: c for c in (parse(z.read(x)) for x in z.namelist() if x.endswith('.class') and x.startswith(prefix))}


def find(mca, owner, kind, key):
    """True / False, or None when the search leaves MCA (Minecraft's own classes: not checked here)."""
    todo, left = [owner], False
    while todo:
        c = mca.get(todo.pop())
        if c is None:
            left = True
            continue
        if key in c[kind]:
            return True
        todo += [x for x in [c['super']] + c['ifs'] if x and x != 'java/lang/Object']
    return None if left else False


def split(sel):
    """'Lowner;name(desc)ret', 'name(desc)ret' or 'name' -> owner, name, desc"""
    owner = None
    if sel.startswith('L') and ';' in sel.split('(')[0]:
        owner, sel = sel[1:].split(';', 1)
    for c in '(:':
        if c in sel:
            i = sel.index(c)
            return owner, sel[:i], sel[i:].lstrip(':')
    return owner, sel, None


def as_list(v):
    return v if isinstance(v, list) else [] if v is None else [v]


def check(ours, mca):
    bad = set()
    for c in ours.values():
        for n in c['classes']:
            n = n.lstrip('[')
            n = n[1:-1] if n.startswith('L') and n.endswith(';') else n
            if n.startswith(MCA) and n not in mca:
                bad.add(('class', n, '', c['name']))
        for k, o, n, d in c['refs']:
            if o.startswith(MCA) and o in mca and find(mca, o, 'fields' if k == 'F' else 'methods', (n, d)) is False:
                bad.add(('member', o + '.' + n, d, c['name']))
        for a in c['ann']:
            if not a['@'].endswith('/Mixin;'):
                continue
            targets = [v[1][1:-1] for v in as_list(a.get('value'))] + [v.replace('.', '/') for v in as_list(a.get('targets'))]
            for t in targets:
                if not t.startswith(MCA):
                    continue
                if t not in mca:
                    bad.add(('mixin class', t, '', c['name']))
                    continue
                for kind in ('fields', 'methods'):
                    for (nm, ds), (_, an) in c[kind].items():
                        for x in an:
                            if x['@'].endswith('/Shadow;') and find(mca, t, kind, (nm.removeprefix('shadow$'), ds)) is False:
                                bad.add(('shadow', t + '.' + nm, ds, c['name']))
                            if x['@'].endswith(('/Accessor;', '/Invoker;')):
                                w = x.get('value')
                                pool = mca[t]['fields'] if x['@'].endswith('/Accessor;') else mca[t]['methods']
                                if w and not any(k[0] == w for k in pool):
                                    bad.add(('accessor', t + '.' + w, '', c['name']))
                            sels = as_list(x.get('method'))
                            if not sels or not all(isinstance(s, str) for s in sels):
                                continue
                            hit = []
                            for s in sels:
                                _, mn, md = split(s)
                                hit += [v[0] for k, v in mca[t]['methods'].items()
                                        if (k[0] == mn or mn.endswith('*') and k[0].startswith(mn[:-1])) and (md is None or k[1] == md)]
                            if not hit:
                                bad.add(('hook method', t + '.' + '|'.join(sels), '', c['name'] + '.' + nm))
                                continue
                            for at in as_list(x.get('at')):
                                tg = at.get('target') if isinstance(at, dict) else None
                                if not tg:
                                    continue
                                o, n, d = split(tg)
                                used = set().union(*(mca[t]['calls'](h) for h in hit))
                                if not any(u[1] == n and (d is None or u[2] == d) and (o is None or u[0] == o) for u in used):
                                    bad.add(('hook call', t + '.' + '|'.join(sels) + ' -> ' + tg, '', c['name'] + '.' + nm))
    return bad


if __name__ == '__main__':
    ours = load(sys.argv[1], 'com/mcaaiexpansion/')
    results = [(j, check(ours, load(j, MCA))) for j in sys.argv[2:]]
    for i, (j, _) in enumerate(results):
        print('[%d] %s: %d missing' % (i, j.replace('\\', '/').split('/')[-1], len(results[i][1])))
    for b in sorted(set().union(*(r for _, r in results))):
        print(''.join(str(i) if b in r else '-' for i, (_, r) in enumerate(results)), *b)
