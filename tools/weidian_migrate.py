"""Supervised, read-only collection of Weidian's three open cabinet screens over ADB."""
import argparse
import base64
import hashlib
import json
import re
import struct
import subprocess
import threading
import time
import urllib.request
from decimal import Decimal
from pathlib import Path

CABINETS = [("我的汉服呀～", "汉服", 188), ("我的lo裙呀～", "Lolita", 67), ("我的lo鞋呀～", "Lo鞋", 16)]
STATUSES = {"已拥有": 263, "待发货": 4, "待补尾款": 4}
BUYER = 'com.koudai.weidian.buyer'
APP = 'com.example.wardrobe'
RUNNER = APP + '.test/androidx.test.runner.AndroidJUnitRunner'
READER = APP + '.WeidianMigrationTest#readCabinetScreen'


def check(ok, message):
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def save(path, data):
    if path.exists():
        check(path.read_bytes() == data, 'Existing file differs: ' + str(path))
    else:
        with path.open('xb') as f:
            f.write(data)


def record(path, obj):
    save(path, (json.dumps(obj, ensure_ascii=False, indent=2) + '\n').encode())


def money(value):
    amount = Decimal(value.strip().lstrip('¥￥')) * 100
    check(amount == int(amount) and amount >= 0, 'Invalid amount')
    return int(amount)


class Screen:
    def __init__(self, serial):
        self.adb = ['adb', '-s', serial, 'shell']
        self.stamp = 0
        self.ns = []
        self.lock = threading.Condition()
        self.start()

    def start(self):
        self.started = time.monotonic()
        self.ns = []
        self.proc = subprocess.Popen(self.adb + ['am', 'instrument', '-w', '-r', '-e', 'class', READER,
                                     '-e', 'weidian', 'readCabinet', RUNNER], stdout=subprocess.PIPE)
        threading.Thread(target=self.listen, args=(self.proc,), daemon=True).start()

    def listen(self, process):
        for line in process.stdout:
            if line.startswith(b'INSTRUMENTATION_STATUS: cabinet='):
                rows = json.loads(base64.b64decode(line.split(b'cabinet=', 1)[1]))
                with self.lock:
                    if process is not self.proc:
                        return
                    self.ns = rows
                    self.stamp = time.monotonic()
                    self.lock.notify_all()

    def wait(self, ready, after=0, timeout=12):
        end = time.monotonic() + timeout
        with self.lock:
            while time.monotonic() < end:
                if time.monotonic() - max(self.started, self.stamp) > 2.1 or self.proc.poll() is not None:
                    self.close()
                    self.start()
                if self.ns and self.stamp > max(after, time.monotonic() - 1.5) and ready(self.ns):
                    return self.ns
                self.lock.wait(.2)
            print("Screen labels:", [n[0][:14] for n in self.ns][:22], flush=True)
            raise TimeoutError('Check phone focus and visible Weidian screen')

    def action(self, *args):
        check(self.ns and time.monotonic() - self.stamp < 2, 'Stale screen')
        cmd = 'dumpsys window | grep mCurrentFocus | grep -q ' + BUYER + ' && input ' + ' '.join(map(str, args))
        subprocess.run(self.adb + [cmd], check=True, timeout=12)
        return time.monotonic() - .09

    def tap(self, node):
        _, x, y, r, b, _ = node
        check(x < r and 0 <= y < b <= 2344, 'Not visible')
        return self.action('tap', (x+r)//2, (y+b)//2)

    def back(self):
        row = self.wait(lambda ns: ns[0][0] == '\ue72e' and ns[0][1:3] == [22, 140])[0]
        return self.tap(row)

    def close(self):
        # Stop only this local ADB stream. The test itself has a fixed lifetime.
        if self.proc.poll() is None:
            self.proc.terminate()


def has(ns, text):
    return any(n[0].strip() == text for n in ns)


def home(ns):
    return has(ns, '我的柜子') and all(has(ns, name) for name, _, _ in CABINETS)


def listing(ns):
    return has(ns, '人气值') and has(ns, '已收录') and not home(ns)


def detail(ns):
    return has(ns, '拥有状态') and has(ns, '数量') and any(n[5] for n in ns)


def enter(screen, i):
    ns = screen.wait(home)
    name, _, count = CABINETS[i]
    check(has(ns, '已收录 ' + str(count)), 'Cabinet count changed')
    title = next(n for n in ns if n[0] == name)
    check(title[4] - title[2] >= 40, 'Open top of 我的柜子 first')
    t = screen.tap(title)
    ns = screen.wait(lambda a: listing(a) and has(a, name) and has(a, str(count)), t)
    total = next(n[0] for n in ns if n[0].startswith('¥'))
    print(name, count, total, flush=True)
    return money(total)


def dimensions(data):
    if data[:4] == b'RIFF' and data[8:12] == b'WEBP':
        kind = data[12:16]
        if kind == b'VP8X':
            return tuple(int.from_bytes(data[p:p+3], 'little') + 1 for p in [24, 27])
        if kind == b'VP8 ':
            return struct.unpack_from('<HH', data, 26)
        if kind == b'VP8L':
            bits = int.from_bytes(data[21:25], 'little')
            return (bits & 16383)+1, ((bits >> 14) & 16383)+1
    if data.startswith(b'\x89PNG'):
        return struct.unpack_from('>II', data, 16)
    if data.startswith(b'\xff\xd8'):
        i = 2
        while data[i] == 255:
            if data[i+1] in (192, 193, 194):
                return struct.unpack_from('>HH', data, i+5)[::-1]
            i += 2 + int.from_bytes(data[i+2:i+4], 'big')
    raise ValueError('Unsupported image')


def photo(base, key):
    # Use the image label displayed by Weidian and the URL format from its Copy Image Link menu.
    match = re.fullmatch(r'(?:cabinet|img)[A-Za-z0-9._-]*_(\d+)_(\d+)(?:\.[A-Za-z0-9]+)?', key)
    check(match, 'Unknown image label ' + key[:80])
    url = 'https://si.geilicdn.com/' + key + '.webp'
    want = tuple(map(int, match.groups()))
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url, timeout=12) as response:
                check(response.url.startswith('https://si.geilicdn.com/'), 'Unexpected image origin')
                data = response.read(32000000)
            actual = dimensions(data)
            check(actual == want, 'Image resolution ' + str((actual, want)))
            digest = sha(data)
            save(base / (digest + '.img'), data)
            return digest, actual
        except (OSError, ValueError):
            if attempt == 2:
                raise
            time.sleep(.7)


def sample(screen, base):
    ns = screen.wait(lambda ns: home(ns) or listing(ns) or detail(ns))
    if detail(ns):
        screen.wait(listing, screen.back())
        ns = screen.ns
    if listing(ns):
        screen.wait(home, screen.back())
    for i, (_, category, count) in enumerate(CABINETS):
        total = enter(screen, i)
        ns = screen.wait(lambda a: any(n[5] and n[0].startswith('cabinet') and n[1] == 81 for n in a))
        node = next(n for n in ns if n[5] and n[0].startswith('cabinet') and n[1] == 81)
        index = ns.index(node)
        fields = [n[0] for n in ns[index+1:index+4]]
        ns = screen.wait(lambda a: detail(a) and has(a, node[0]), screen.tap(node))
        labels = [n[0] for n in ns if not n[5]][1:]
        keys = list(dict.fromkeys(n[0] for n in ns if n[5]))
        print(category, fields, labels, 'photos', len(keys), flush=True)
        photos = [photo(base, key) for key in keys]
        print('verified', [p[1] for p in photos], flush=True)
        check(fields[0] in labels and fields[2] in labels, 'Sample differs')
        record(base / ('sample-' + str(i) + '.json'), dict(total=total, fields=fields, labels=labels, keys=keys, photos=photos))
        screen.wait(listing, screen.back())
        screen.wait(home, screen.back())


def cards(ns):
    result = []
    for ix, n in enumerate(ns):
        if n[5] and n[1] in (81, 407, 736) and n[3]-n[1] >= 250:
            fields = []
            for following in ns[ix+1:ix+6]:
                if following[5]:
                    break
                fields.append(following[0])
            result.append((n, fields))
    return result


def visible_key(key):
    return key and not key.startswith('yH5BAE') and 'data:image' not in key


def get_card(s, i, index):
    name, _, count = CABINETS[i]
    for _ in range(42):
        ns = s.wait(lambda a: listing(a) and has(a, name) and has(a, str(count)) and len(cards(a)) > 0)
        rows = cards(ns)
        check(len(rows) <= count and rows[0][1][0] == s.first, 'Unexpected ordering or grid')
        if len(rows) > index:
            node, fields = rows[index]
            if node[2] < 265:
                s.action('swipe', 506, 720, 500, 1520, 550)
                time.sleep(.73)
                s.wait(listing, time.monotonic())
                continue
            safe = node[1] < 730 or node[4] < 1800 or node[2] > 2100
            if safe and node[2] <= 2120 and node[4]-node[2] >= 220:
                if visible_key(node[0]):
                    return node, fields
                time.sleep(.14)
                continue
        visible = [k for k,(node, _) in enumerate(rows) if 265 <= node[2] <= 2070]
        stride = 1220 if not visible or index - max(visible) >= 6 else 910
        s.action('swipe', 512, 1870, 510, 1870-stride, 570)
        time.sleep(.77)
        s.wait(listing, time.monotonic())
    raise ValueError('Cannot locate card ' + str(index))


def acquire(s, base, i, index, retries=2):
    node, fields = get_card(s, i, index)
    check(fields and fields[-1] in STATUSES, 'Missing status ' + str(fields))
    t = s.action('tap', node[1]+32, (node[2]+node[4])//2)
    ns = s.wait(lambda a: detail(a) and any(n[5] and visible_key(n[0]) for n in a), t)
    if not (has(ns, node[0]) and has(ns, fields[-1])):
        check(retries > 0, 'Card changed, check before proceeding')
        s.wait(listing, s.back())
        return acquire(s, base, i, index, retries-1)
    labels = [n[0] for n in ns if not n[5]][1:]
    keys = list(dict.fromkeys(n[0] for n in ns if n[5]))
    check(keys[0] == node[0] and all(visible_key(k) for k in keys), 'Incomplete photo set')
    check(fields[0] in labels, 'Name differs: ' + str((fields, labels[:2])))
    row = dict(index=index, cabinet=i, fields=fields, labels=labels, keys=keys)
    record(base / f'row-{i}-{index:03}.json', row)
    s.wait(listing, s.back())
    return row


def fetch_photos(base, keys):
    for key in keys:
        try:
            location = base / ('file-' + sha(key.encode()) + '.json')
            if not location.exists():
                digest, dims = photo(base, key)
                record(location, dict(key=key, hash=digest, size=dims))
        except Exception as error:
            print('Image pending', str(error)[:90], flush=True)


def collect(s, base):
    from concurrent.futures import ThreadPoolExecutor
    for i in range(3):
        sample_row = json.loads((base / f'sample-{i}.json').read_text('utf8'))
        check(len(sample_row['photos']) > 0, 'Sample first')
        for entry, key in zip(sample_row['photos'], sample_row['keys']):
            record(base / ('file-' + sha(key.encode()) + '.json'), dict(key=key, hash=entry[0], size=entry[1]))
    ns = s.wait(lambda a: detail(a) or listing(a) or home(a))
    if detail(ns):
        ns = s.wait(listing, s.back())
    with ThreadPoolExecutor(max_workers=3) as pool:
        for i, (name, _, count) in enumerate(CABINETS):
            sample_row = json.loads((base / f'sample-{i}.json').read_text('utf8'))
            todo = []
            for index in range(count):
                path = base / f'row-{i}-{index:03}.json'
                if path.exists():
                    pool.submit(fetch_photos, base, json.loads(path.read_text('utf8'))['keys'])
                else:
                    todo.append(index)
            if not todo:
                continue
            ns = s.wait(lambda a: home(a) or listing(a))
            if listing(ns) and not has(ns, name):
                ns = s.wait(home, s.back())
            if home(ns):
                check(enter(s, i) == sample_row['total'], 'Cabinet total changed')
            s.first = sample_row['fields'][0]
            for index in todo:
                row = acquire(s, base, i, index)
                pool.submit(fetch_photos, base, row['keys'])
                if (index+1) % 10 == 0 or index == todo[0] or index+1 == count:
                    print(time.strftime('%H:%M:%S'), name, index+1, '/', count, flush=True)
            s.wait(home, s.back())


def read_json(path):
    return json.loads(path.read_text(encoding='utf8'))


def convert(base, i, index, row):
    """Keep the original notes. Attribute labels not covered by the app go on their own line."""
    check((row['index'], row['cabinet']) == (index, i), 'Record position mismatch')
    name, category, _ = CABINETS[i]
    labels = row['labels']
    if re.fullmatch(r'1/\d+', labels[0]):
        check(int(labels[0][2:]) == len(row['keys']), 'Incomplete gallery')
        labels = labels[1:]
    fields = row['fields']
    check(len(fields) == 3 and labels[0] == fields[0] and labels[6] == fields[2], 'Different list and item')
    check(labels[1:9:2] == ['类型', '数量', '拥有状态', '单价'], 'Unexpected detail labels')
    check(labels[6] in STATUSES, 'Unknown status')
    qty = int(labels[4])
    unit = money(labels[8])
    check(qty > 0 and money(fields[1]) in (unit, unit*qty), 'Amount mismatch')
    other = []
    if labels[2].casefold() != category.casefold():
        other.append('微店类型：' + labels[2])
    values = {}
    breakdown = {}
    position = 9
    while position < len(labels):
        key = labels[position]
        if key in ('尺寸', '店铺', '备注', '购买渠道'):
            check(key not in values and position + 1 < len(labels), 'Incomplete details')
            values[key] = labels[position + 1]
            position += 2
        else:
            check('：' in key, 'Unexpected field ' + key[:16])
            label, value = key.split('：', 1)
            check(label not in breakdown, 'Duplicate field')
            breakdown[label] = value
            position += 1
    item = dict(name=labels[0], status=labels[6], size=values.get('尺寸', ''), shop=values.get('店铺', ''),
                quantity=qty, unitCents=unit, platform=values.get('购买渠道', ''), images=[])
    if set(breakdown) == {'定金', '尾款'} and sum(map(money, breakdown.values())) == unit:
        item.update(depositCents=money(breakdown['定金']), balanceCents=money(breakdown['尾款']))
    elif breakdown:
        other.append('微店明细（已按单价计入）：' + '，'.join(k + '：' + v for k, v in breakdown.items()))
    item['notes'] = '\n'.join(filter(None, [values.get('备注', ''), *other]))
    check(len(row['keys']) > 0, 'Missing pictures')
    for key in row['keys']:
        info = read_json(base / ('file-' + sha(key.encode()) + '.json'))
        check(info['key'] == key and re.fullmatch('[0-9a-f]{64}', info['hash']), 'Image key mismatch')
        data = (base / (info['hash'] + '.img')).read_bytes()
        check(sha(data) == info['hash'] and list(dimensions(data)) == info['size'], 'Image validation failed')
        item['images'].append(info['hash'])
    return item


def prepare(base, revision, existing):
    from collections import Counter
    summary = dict(revision=revision, existingWardrobes=existing[0], existingItems=existing[1],
                   existingDrafts=existing[2], wardrobes=[])
    statuses = Counter()
    for i, (name, category, count) in enumerate(CABINETS):
        sample_row = read_json(base / f'sample-{i}.json')
        entries = []
        for index in range(count):
            row = read_json(base / f'row-{i}-{index:03}.json')
            if index == 0:
                for field in ('keys', 'labels', 'fields'):
                    check(row[field] == sample_row[field], 'Sample changed')
            item = convert(base, i, index, row)
            entries.append(item)
            statuses[item['status']] += 1
        total = sum(item['unitCents'] * item['quantity'] for item in entries)
        check(total == sample_row['total'], f'{name} totals differ {total} vs {sample_row["total"]}')
        summary['wardrobes'].append(dict(name=name, category=category, items=entries))
    check(statuses == STATUSES, 'Progress states differ')
    record(base / 'manifest.json', summary)
    return summary


def stage(serial, base):
    """Copy a verified archive into this debug app's private cache only. Never commit from here."""
    import io
    import tarfile
    manifest = read_json(base / 'manifest.json')
    payload = (base / 'manifest.json').read_bytes()
    key = sha(payload)
    digests = sorted({d for w in manifest['wardrobes'] for r in w['items'] for d in r['images']})
    prefix = 'cache/weidian-' + key
    adb = ['adb', '-s', serial]
    def shell(*args):
        return subprocess.check_output(adb + ['shell', 'run-as', APP, *args], timeout=90).decode()
    check(shell('pwd').strip().endswith('/' + APP), 'Wrong app')
    check(not shell('sh', '-c', '"if test -L ' + prefix + '; then echo link; fi"').strip(), 'Unsafe cache')
    contents = {'manifest.json': key}
    for h in digests:
        check(re.fullmatch('[0-9a-f]{64}', h), 'Invalid file name')
        contents[h + '.img'] = h
    subprocess.run(adb + ['shell', 'run-as', APP, 'mkdir', '-p', prefix], check=True, timeout=15)
    present = set(shell('ls', '-1', prefix).splitlines())
    check(present <= set(contents), 'Unexpected staging files')
    paths = [p for p in contents if p not in present]
    cached = sorted(present)
    for start in range(0, len(cached), 24):
        batch = cached[start:start+24]
        remote = shell('sha256sum', *[prefix + '/' + p for p in batch])
        check({line.split()[-1]: line.split()[0] for line in remote.splitlines()} ==
              {prefix + '/' + p: contents[p] for p in batch}, 'Existing cache mismatch')
    for i in range(0, len(paths), 24):
        buf = io.BytesIO()
        group = paths[i:i+24]
        with tarfile.open(fileobj=buf, mode='w') as tar:
            for path in group:
                data = (base / path).read_bytes()
                check(sha(data) == contents[path], 'Source changed')
                info = tarfile.TarInfo(path)
                info.mode = 0o600
                info.mtime = int(time.time())
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
        subprocess.run(adb + ['exec-in', 'run-as', APP, 'tar', '-C', prefix, '-xf', '-'],
                       input=buf.getvalue(), timeout=150, check=True)
        last = prefix + '/' + group[-1]
        for _ in range(50):
            time.sleep(.2)
            if group[-1] in shell('ls', '-1', prefix).splitlines():
                if shell('sha256sum', last).split()[0] == contents[group[-1]]:
                    break
        else:
            raise TimeoutError('Device did not finish receiving the image batch')
        remote = shell('sha256sum', *[prefix + '/' + p for p in group])
        check({line.split()[-1]: line.split()[0] for line in remote.splitlines()} ==
              {prefix + '/' + p: contents[p] for p in group}, 'Staged data differs')
        print('Verified files:', min(i+24, len(paths)), '/', len(paths), flush=True)
    print('Validated manifest SHA256', key, flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('serial')
    parser.add_argument('folder', type=Path)
    actions = parser.add_mutually_exclusive_group()
    actions.add_argument('--collect', action='store_true')
    actions.add_argument('--prepare', nargs=4, type=int, metavar=('REVISION', 'CABINETS', 'ITEMS', 'DRAFTS'))
    actions.add_argument('--stage', action='store_true')
    args = parser.parse_args()
    if args.prepare:
        data = prepare(args.folder, args.prepare[0], args.prepare[1:])
        print('Validated counts', [len(w['items']) for w in data['wardrobes']])
        raise SystemExit(0)
    if args.stage:
        stage(args.serial, args.folder)
        raise SystemExit(0)
    screen = Screen(args.serial)
    try:
        if args.collect:
            collect(screen, args.folder)
        else:
            sample(screen, args.folder)
    finally:
        screen.close()
