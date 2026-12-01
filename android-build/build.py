"""「此刻」原生 APK 构建：aapt2 + javac + d8 + zipalign + apksigner，无需 Gradle / 联网。"""
import glob
import locale
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))


def find_toolchain():
    candidates = []
    if os.environ.get('ANDROID_TOOLCHAIN'):
        candidates.append(os.environ['ANDROID_TOOLCHAIN'])
    candidates.append(os.path.join(os.path.expanduser('~'), '.workbuddy', 'android-toolchain'))
    candidates.append(os.path.join(ROOT, 'env'))
    for c in candidates:
        if (os.path.isfile(os.path.join(c, 'jdk', 'bin', 'java.exe')) and
                os.path.isfile(os.path.join(c, 'sdk', 'platforms', 'android-34', 'android.jar'))):
            return c
    return candidates[-1]


ENV = find_toolchain()
print('toolchain: ' + ENV, flush=True)
JDK = os.path.join(ENV, 'jdk')
SDK = os.path.join(ENV, 'sdk')
BT = os.path.join(SDK, 'build-tools', '34.0.0')
ANDROID_JAR = os.path.join(SDK, 'platforms', 'android-34', 'android.jar')
LIB = os.path.join(BT, 'lib')

SRC = os.path.join(ROOT, 'android')
OUT = os.path.join(ROOT, 'build')
DIST = os.path.join(ROOT, 'dist')

JAVA = os.path.join(JDK, 'bin', 'java.exe')
JAVAC = os.path.join(JDK, 'bin', 'javac.exe')
KEYTOOL = os.path.join(JDK, 'bin', 'keytool.exe')
AAPT2 = os.path.join(BT, 'aapt2.exe')
ZIPALIGN = os.path.join(BT, 'zipalign.exe')
D8_JAR = os.path.join(LIB, 'd8.jar')
APKSIGNER_JAR = os.path.join(LIB, 'apksigner.jar')
KEYSTORE = os.path.join(ROOT, 'moment-release.jks')
APK_NAME = 'cike-moment-v2.0.apk'
KEY_ALIAS = 'moment'
KEY_PASS = 'moment2026'


def log(msg):
    print(msg, flush=True)


def run(args, allow_fail=False):
    log('$ ' + ' '.join(os.path.basename(a) if a.startswith(ROOT) else a for a in args[:6]) + ' ...')
    p = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                       text=True, encoding=locale.getpreferredencoding(False),
                       errors='replace')
    if p.returncode != 0:
        log((p.stdout or '')[-6000:])
        if not allow_fail:
            raise SystemExit('command failed (%d)' % p.returncode)
    elif p.stdout and p.stdout.strip():
        log('  ' + p.stdout.strip()[-800:])
    return p


def check():
    needed = [JAVA, JAVAC, KEYTOOL, AAPT2, ZIPALIGN, ANDROID_JAR, D8_JAR, APKSIGNER_JAR]
    missing = [p for p in needed if not os.path.exists(p)]
    if missing:
        log('MISSING TOOLS:')
        for m in missing:
            log('  ' + m)
        raise SystemExit('build environment not ready')
    icons = glob.glob(os.path.join(SRC, 'res', 'mipmap-*', 'ic_launcher.png'))
    if len(icons) < 5:
        raise SystemExit('run make_icons.py first (need 5 launcher icons)')
    javas = glob.glob(os.path.join(SRC, 'java', '**', '*.java'), recursive=True)
    if not javas:
        raise SystemExit('no java sources found')
    log('environment OK (%d java sources, %d icons)' % (len(javas), len(icons)))


def main():
    check()
    if os.path.exists(OUT):
        shutil.rmtree(OUT)
    os.makedirs(OUT)
    os.makedirs(DIST, exist_ok=True)
    classes = os.path.join(OUT, 'classes')
    dexdir = os.path.join(OUT, 'dex')
    os.makedirs(classes)
    os.makedirs(dexdir)

    flat = os.path.join(OUT, 'flat.zip')
    run([AAPT2, 'compile', '--dir', os.path.join(SRC, 'res'), '-o', flat])

    base = os.path.join(OUT, 'base.apk')
    link = [AAPT2, 'link', '-o', base, '-I', ANDROID_JAR,
            '--manifest', os.path.join(SRC, 'AndroidManifest.xml'),
            '-R', flat, '--auto-add-overlay',
            '--min-sdk-version', '24', '--target-sdk-version', '33']
    assets = os.path.join(SRC, 'assets')
    if os.path.isdir(assets):
        link += ['-A', assets]
    run(link)

    java_files = glob.glob(os.path.join(SRC, 'java', '**', '*.java'), recursive=True)
    log('compiling %d java sources' % len(java_files))
    run([JAVAC, '-encoding', 'UTF-8', '-source', '8', '-target', '8',
         '-Xlint:-options', '-nowarn', '-cp', ANDROID_JAR, '-d', classes] + java_files)

    class_files = glob.glob(os.path.join(classes, '**', '*.class'), recursive=True)
    log('dexing %d classes' % len(class_files))
    # Windows 命令行上限约 32K：类一多，把 293 个 .class 路径逐个喂给 d8 会报
    # 「文件名或扩展名太长」。先打成一个 jar，d8 只收一个输入参数。
    classes_jar = os.path.join(OUT, 'classes.jar')
    with zipfile.ZipFile(classes_jar, 'w') as zj:
        for cf in class_files:
            arc = os.path.relpath(cf, classes).replace(os.sep, '/')
            zj.write(cf, arc)
    run([JAVA, '-cp', D8_JAR, 'com.android.tools.r8.D8', '--lib', ANDROID_JAR,
         '--min-api', '24', '--output', dexdir, classes_jar])

    dex = os.path.join(dexdir, 'classes.dex')
    if not os.path.exists(dex):
        raise SystemExit('d8 did not produce classes.dex')
    merged = os.path.join(OUT, 'merged.apk')
    with zipfile.ZipFile(base) as src:
        entries = [(i, src.read(i.filename)) for i in src.infolist()]
    with zipfile.ZipFile(merged, 'w') as dst:
        for info, data in entries:
            zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zi.create_system = info.create_system
            dst.writestr(zi, data)
        dst.write(dex, 'classes.dex', zipfile.ZIP_DEFLATED)
    log('classes.dex merged (%d bytes)' % os.path.getsize(dex))

    aligned = os.path.join(OUT, 'aligned.apk')
    run([ZIPALIGN, '-f', '4', merged, aligned])

    if not os.path.exists(KEYSTORE):
        run([KEYTOOL, '-genkeypair', '-alias', KEY_ALIAS, '-keyalg', 'RSA',
             '-keysize', '2048', '-validity', '10000', '-keystore', KEYSTORE,
             '-storepass', KEY_PASS, '-keypass', KEY_PASS,
             '-dname', 'CN=CiKe Moment, OU=Personal, O=CiKe, L=CN, ST=CN, C=CN'])

    apk = os.path.join(DIST, APK_NAME)
    if os.path.exists(apk):
        os.remove(apk)
    run([JAVA, '-cp', APKSIGNER_JAR, 'com.android.apksigner.ApkSignerTool',
         'sign', '--ks', KEYSTORE, '--ks-key-alias', KEY_ALIAS,
         '--ks-pass', 'pass:' + KEY_PASS, '--key-pass', 'pass:' + KEY_PASS,
         '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true',
         '--v3-signing-enabled', 'true', '--out', apk, aligned])
    run([JAVA, '-cp', APKSIGNER_JAR, 'com.android.apksigner.ApkSignerTool',
         'verify', '--verbose', apk])

    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
    required = ['AndroidManifest.xml', 'classes.dex', 'resources.arsc']
    for r in required:
        log(('OK   ' if r in names else 'MISS ') + r)
        if r not in names:
            raise SystemExit('APK missing ' + r)

    size = os.path.getsize(apk)
    log('APK READY: %s  (%d bytes / %.2f MB)' % (apk, size, size / 1048576.0))


if __name__ == '__main__':
    try:
        main()
    except Exception as e:
        log('BUILD ERROR: %r' % (e,))
        sys.exit(1)
