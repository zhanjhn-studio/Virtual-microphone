#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""纯手工程序化构建 Android APK：
   javac -> d8(classes.dex) -> 手工二进制 AndroidManifest.xml(AXML) -> zip -> apksigner
   不依赖 aapt2（本机是 arm64，Google 的 aapt2 是 x86_64，跑不了）。"""

import os, sys, glob, struct, shutil, subprocess, zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
SDK = '/opt/android-sdk'
JAR = os.path.join(SDK, 'platforms/android-34/android.jar')
BT = os.path.join(SDK, 'build-tools/34.0.0')
OUT = os.path.join(ROOT, 'build')
STAGE = os.path.join(OUT, 'stage')
DEXDIR = os.path.join(OUT, 'dex')
CLASSES = os.path.join(OUT, 'classes')
PKG = 'com.dsh.voiceamp'

NS_ANDROID = 'http://schemas.android.com/apk/res/android'

# android.R.attr.* 资源 ID（已用 javap 从 android.jar 校验）
ATTRS = {
    'label': 0x01010001,
    'name': 0x01010003,
    'exported': 0x01010010,
    'screenOrientation': 0x0101001e,
    'minSdkVersion': 0x0101020c,
    'versionCode': 0x0101021b,
    'versionName': 0x0101021c,
    'targetSdkVersion': 0x01010270,
}

TYPE_STRING = 0x03
TYPE_INT = 0x10
TYPE_BOOL = 0x12


# ---------------- AXML 写入 ----------------

class Pool:
    def __init__(self):
        self.items = []
        self.index = {}

    def add(self, s):
        if s not in self.index:
            self.index[s] = len(self.items)
            self.items.append(s)
        return self.index[s]


class El:
    def __init__(self, tag, attrs=None, children=None, ns=None):
        self.tag = tag
        self.attrs = attrs or []
        self.children = children or []
        self.ns = ns


def attr(name, value, ns=NS_ANDROID, kind='str', raw=None):
    return dict(ns=ns, name=name, type=kind,
                value=value,
                raw=raw if raw is not None else (str(value) if kind != 'bool' else ('true' if value else 'false')))


def attr_int(name, value):
    return attr(name, value, kind='int')


def attr_bool(name, value):
    return attr(name, value, kind='bool')


def attr_enum(name, name_str, value):
    return attr(name, value, kind='int', raw=name_str)


def string_pool_chunk(strings):
    offsets = []
    data = bytearray()
    for s in strings:
        offsets.append(len(data))
        b = s.encode('utf-16-le')
        n = len(b) // 2
        assert n < 0x8000, 'string too long: %r' % s
        data += struct.pack('<H', n) + b + b'\x00\x00'
    while len(data) % 4:
        data += b'\x00'
    count = len(strings)
    start = 28 + 4 * count
    size = start + len(data)
    out = bytearray()
    out += struct.pack('<HHI', 0x0001, 28, size)
    out += struct.pack('<IIIII', count, 0, 0, start, 0)
    for o in offsets:
        out += struct.pack('<I', o)
    out += data
    return bytes(out)


def res_map_chunk(ids):
    return struct.pack('<HHI', 0x0180, 8, 8 + 4 * len(ids)) + b''.join(struct.pack('<I', i) for i in ids)


def node(t, payload):
    return struct.pack('<HHI', t, 16, 16 + len(payload)) + struct.pack('<II', 1, 0xFFFFFFFF) + payload


def emit(pool, el, out):
    ns_i = 0xFFFFFFFF if el.ns is None else pool.add(el.ns)
    name_i = pool.add(el.tag)
    attrs = sorted(el.attrs, key=lambda a: ATTRS.get(a['name'], 0))
    payload = bytearray()
    payload += struct.pack('<IIHHHHHH', ns_i, name_i, 20, 20, len(attrs), 0, 0, 0)
    for a in attrs:
        a_ns = 0xFFFFFFFF if a['ns'] is None else pool.add(a['ns'])
        a_name = pool.add(a['name'])
        raw = 0xFFFFFFFF if a['raw'] is None else pool.add(a['raw'])
        kind = a['type']
        if kind == 'str':
            dtype, dval = TYPE_STRING, pool.add(a['value'])
        elif kind == 'int':
            dtype, dval = TYPE_INT, int(a['value'])
        else:
            dtype, dval = TYPE_BOOL, (0xFFFFFFFF if a['value'] else 0)
        payload += struct.pack('<III', a_ns, a_name, raw)
        payload += struct.pack('<HBBI', 8, 0, dtype, dval)
    out.append(node(0x0102, bytes(payload)))
    for ch in el.children:
        emit(pool, ch, out)
    out.append(node(0x0103, struct.pack('<II', ns_i, pool.add(el.tag))))


def build_axml(root):
    pool = Pool()
    names_sorted = sorted(ATTRS, key=lambda k: ATTRS[k])
    for n in names_sorted:
        pool.add(n)
    pool.add('package')
    ids = [ATTRS[n] for n in names_sorted]
    pool.add('android')
    pool.add(NS_ANDROID)
    out = []
    out.append(node(0x0100, struct.pack('<II', pool.add('android'), pool.add(NS_ANDROID))))
    emit(pool, root, out)
    out.append(node(0x0101, struct.pack('<II', pool.add('android'), pool.add(NS_ANDROID))))
    body = string_pool_chunk(pool.items) + res_map_chunk(ids) + b''.join(out)
    return struct.pack('<HHI', 0x0003, 8, 8 + len(body)) + body


def manifest_tree():
    return El('manifest', [
        dict(ns=None, name='package', type='str',
             value=PKG, raw=PKG),
        attr_int('versionCode', 4),
        attr('versionName', '1.3', kind='str'),
    ], [
        El('uses-permission', [attr('name', 'android.permission.RECORD_AUDIO')]),
        El('uses-sdk', [attr_int('minSdkVersion', 24),
                        attr_int('targetSdkVersion', 34)]),
        El('application', [attr('label', '虚拟麦克风', kind='str')], [
            El('activity', [
                attr('name', '.MainActivity'),
                attr_bool('exported', True),
                attr_enum('screenOrientation', 'portrait', 1),
            ], [
                El('intent-filter', [], [
                    El('action', [attr('name', 'android.intent.action.MAIN')]),
                    El('category', [attr('name', 'android.intent.category.LAUNCHER')]),
                ]),
            ]),
        ]),
    ])


# ---------------- 构建 ----------------

def sh(cmd):
    print('$', ' '.join(cmd))
    r = subprocess.run(cmd)
    if r.returncode != 0:
        sys.exit('失败：' + ' '.join(cmd))


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    for d in (STAGE, DEXDIR, CLASSES):
        os.makedirs(d, exist_ok=True)

    java_files = sorted(glob.glob(os.path.join(ROOT, 'src', '**', '*.java'), recursive=True))
    if not java_files:
        sys.exit('没有 Java 源文件')
    sh(['javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-Xlint:-options', '-classpath', JAR, '-d', CLASSES] + java_files)

    class_files = sorted(glob.glob(os.path.join(CLASSES, '**', '*.class'), recursive=True))
    sh([os.path.join(BT, 'd8'), '--lib', JAR, '--min-api', '24',
        '--output', DEXDIR] + class_files)

    axml = build_axml(manifest_tree())
    with open(os.path.join(STAGE, 'AndroidManifest.xml'), 'wb') as f:
        f.write(axml)
    print('AndroidManifest.xml (binary): %d bytes' % len(axml))
    shutil.copy(os.path.join(DEXDIR, 'classes.dex'), os.path.join(STAGE, 'classes.dex'))

    unsigned = os.path.join(OUT, 'voiceamp-unsigned.apk')
    with zipfile.ZipFile(unsigned, 'w', zipfile.ZIP_DEFLATED) as z:
        for n in ('AndroidManifest.xml', 'classes.dex'):
            z.write(os.path.join(STAGE, n), n, compress_type=zipfile.ZIP_DEFLATED)

    ks = os.path.join(ROOT, 'debug.keystore')
    if not os.path.exists(ks):
        sh(['keytool', '-genkeypair', '-keystore', ks, '-alias', 'androiddebugkey',
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-storepass', 'android', '-keypass', 'android',
            '-dname', 'CN=Android Debug,O=Android,C=US'])

    apk = os.path.join(ROOT, 'voiceamp.apk')
    sh([os.path.join(BT, 'apksigner'), 'sign',
        '--ks', ks, '--ks-pass', 'pass:android', '--key-pass', 'pass:android',
        '--ks-key-alias', 'androiddebugkey', '--out', apk, unsigned])
    sh([os.path.join(BT, 'apksigner'), 'verify', '--print-certs', apk])

    print('\nAPK: %s (%.1f KB)' % (apk, os.path.getsize(apk) / 1024.0))

    dest_dir = '/sdcard/Download/DSH-Go'
    os.makedirs(dest_dir, exist_ok=True)
    shutil.copy(apk, os.path.join(dest_dir, 'voiceamp.apk'))
    print('已复制到', os.path.join(dest_dir, 'voiceamp.apk'))


if __name__ == '__main__':
    main()
