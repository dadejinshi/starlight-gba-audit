"""星夜掌机 v31 构建：落槽修复统一 padContainer 坐标（平台互改）。基座 v30/1898 -> 1899/1.8.6★M33，零 smali 补丁、零新素材，只重编 classes3。

基座 v23/1891（1.8.6★M23） -> 1892/1.8.6★M24。素材由
~/workspace/goals/gba/work/v26assets/make_fusion_v24.py 生成：
pads_fusion_gray/black 各29张（主布局键重绘自带2.5D）+ bgs 融合背景4张
（只画机身/屏幕槽/POWER/STARLIGHT一次/喇叭/螺丝，无按键托盘凹槽）。
classes3 仅 PadBuiltin 融合几何/viewport 更新；smali 零补丁（往返逐字节断言）、
.so/classes2/resources 零改动、包名签名不变可覆盖 v23。"""
import hashlib
import os
import shutil
import struct
import subprocess
import sys
import zipfile

HOME = os.path.expanduser("~")
STAR = os.path.join(HOME, "workspace/gba_starlight")
CACHE = os.path.join(STAR, ".buildcache")
WORK = os.path.join(CACHE, "work-v34")
SRC = os.path.join(HOME, "workspace/gba-frontend-lab/src")
BASE_APK = os.path.join(HOME, "workspace/your_files/StarlightGBA-1.8.6-Muse-v33.apk")
OUT_APK = os.path.join(HOME, "workspace/your_files/StarlightGBA-1.8.6-Muse-v34.apk")
ASSETS_SRC = os.path.join(HOME, "workspace/goals/gba/work/v34assets")
JDK = os.path.join(CACHE, "jdk")
BT = os.path.join(CACHE, "bt/android-15")
ANDROID_JAR = os.path.join(CACHE, "platform/android-35/android.jar")
ZXING = os.path.join(CACHE, "dl/zxing-core.jar")
APKTOOL = os.path.join(CACHE, "dl/apktool.jar")
SIGN_DIR = os.path.join(STAR, "signing")
EXPECT_CERT_SHA256 = "04d70953594e1950b78932c6b975f1cbd5421e7ecf1068f3a66a57294fa399f5"
BASE_VERSION_CODE = 1901
BASE_VERSION_NAME = "1.8.6★M33"
NEW_VERSION_CODE = 1902
NEW_VERSION_NAME = "1.8.6★M34"
API = 21  # minSdk；此 api 组装与原 classes.dex 逐字节一致（dex 035）

# 新素材：目录 -> 期望文件数；bgs 文件名与 PadBuiltin.BG_IDS 对应
NEW_ASSET_DIRS = {"bgs": 4}
BG_FILES = {"bg_fusion_gray.png", "bg_fusion_black.png", "bg_fusion_gray_land.png", "bg_fusion_black_land.png"}
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"

def run(cmd, **kw):
    print("+", cmd if isinstance(cmd, str) else " ".join(cmd))
    env = dict(os.environ)
    env["JAVA_HOME"] = JDK
    env["PATH"] = os.path.join(JDK, "bin") + ":" + env.get("PATH", "")
    r = subprocess.run(cmd, shell=isinstance(cmd, str), capture_output=True,
                       text=True, env=env, **kw)
    if r.stdout:
        print(r.stdout[-3000:])
    if r.returncode:
        print(r.stderr[-4000:], file=sys.stderr)
        sys.exit(f"FAIL {r.returncode}: {cmd}")
    return r


def sha(b):
    return hashlib.sha256(b).hexdigest()


def patch_manifest(data: bytes) -> bytes:
    buf = bytearray(data)
    assert struct.unpack_from("<I", buf, 0)[0] == 0x00080003
    strings, pool = [], None
    patched = [False, False]
    off = 8
    while off + 8 <= len(buf):
        ctype, hsize, csize = struct.unpack_from("<HHI", buf, off)
        if csize < 8:
            break
        if ctype == 0x0001:
            count, _s, flags, strings_start, _ss = struct.unpack_from(
                "<IIIII", buf, off + 8)
            pool = (off, strings_start, flags)
            assert not (flags & 0x100), "expected UTF-16 pool"
            for i in range(count):
                rel = struct.unpack_from("<I", buf, off + hsize + i * 4)[0]
                p = off + strings_start + rel
                clen = struct.unpack_from("<H", buf, p)[0]
                if clen & 0x8000:
                    clen = ((clen & 0x7FFF) << 16) | struct.unpack_from("<H", buf, p + 2)[0]
                    p += 2
                strings.append(buf[p + 2:p + 2 + clen * 2].decode("utf-16-le", "replace"))
        elif ctype == 0x0102:
            _l, _c, _ns, name_idx = struct.unpack_from("<IIII", buf, off + 8)
            attr_start, attr_size, attr_count = struct.unpack_from("<HHH", buf, off + 24)
            if strings[name_idx] == "manifest":
                for i in range(attr_count):
                    a = off + 16 + attr_start + i * attr_size
                    _ans, aname, araw = struct.unpack_from("<III", buf, a)
                    _vs, _r0, dtype, dvalue = struct.unpack_from("<HBBI", buf, a + 12)
                    attr = strings[aname]
                    if attr == "versionCode":
                        assert dvalue == BASE_VERSION_CODE, dvalue
                        struct.pack_into("<I", buf, a + 16, NEW_VERSION_CODE)
                        patched[0] = True
                    elif attr == "versionName":
                        assert strings[araw] == BASE_VERSION_NAME, strings[araw]
                        rel = struct.unpack_from("<I", buf, pool[0] + 28 + araw * 4)[0]
                        p = pool[0] + pool[1] + rel
                        new = NEW_VERSION_NAME.encode("utf-16-le")
                        struct.pack_into("<H", buf, p, len(NEW_VERSION_NAME))
                        buf[p + 2:p + 2 + len(new)] = new
                        struct.pack_into("<H", buf, p + 2 + len(new), 0)
                        patched[1] = True
        off += csize
    assert all(patched), patched
    return bytes(buf)


def load_new_assets(base):
    """读 v19 素材并校验：数量、文件名与既有 pads25d 对齐、PNG 魔数。"""
    entries = []
    for d, count in NEW_ASSET_DIRS.items():
        src = os.path.join(ASSETS_SRC, d)
        assert os.path.isdir(src), f"素材目录缺失 {src}"
        files = sorted(f for f in os.listdir(src)
                       if os.path.isfile(os.path.join(src, f)))
        assert len(files) == count, f"{d}: {len(files)} != {count}: {files}"
        if d == "bgs":
            assert set(files) == BG_FILES, f"bgs 文件名应为 {sorted(BG_FILES)}，实际 {files}"
        for f in files:
            data = open(os.path.join(src, f), "rb").read()
            assert data.startswith(PNG_MAGIC), f"{d}/{f} 不是 PNG"
            entries.append((f"assets/{d}/{f}", data))
    print(f"v25 新素材 {len(entries)} 张（圆盘十字2）")
    return entries



def main():
    import shutil
    if os.path.exists(WORK): shutil.rmtree(WORK)
    os.makedirs(WORK)
    with zipfile.ZipFile(BASE_APK) as z: base={n:z.read(n) for n in z.namelist()}
    new_assets=load_new_assets(base)
    manifest=patch_manifest(base["AndroidManifest.xml"])
    unsigned=os.path.join(WORK,"v34-unsigned.apk")
    skip={"AndroidManifest.xml","META-INF/MANIFEST.MF","META-INF/MUSE_KEY.SF","META-INF/MUSE_KEY.RSA"}|{n for n,_ in new_assets}
    with zipfile.ZipFile(BASE_APK) as zin, zipfile.ZipFile(unsigned,"w") as zout:
        for item in zin.infolist():
            if item.filename in skip: continue
            info=zipfile.ZipInfo(item.filename,date_time=item.date_time);info.compress_type=item.compress_type;info.external_attr=item.external_attr
            zout.writestr(info,zin.read(item.filename))
        for name,data in (("AndroidManifest.xml",manifest),)+tuple(new_assets):
            info=zipfile.ZipInfo(name);info.compress_type=zipfile.ZIP_DEFLATED;zout.writestr(info,data)
    aligned=os.path.join(WORK,"v34-aligned.apk")
    run([os.path.join(BT,"zipalign"),"-f","-p","4",unsigned,aligned])
    key_der,cert_der=(os.path.join(WORK,n) for n in ("k.der","c.der"))
    try:
        run(["openssl","pkcs8","-topk8","-nocrypt","-outform","DER","-in",os.path.join(SIGN_DIR,"muse_starlight_key.pem"),"-out",key_der])
        run(["openssl","x509","-outform","DER","-in",os.path.join(SIGN_DIR,"muse_starlight_cert.pem"),"-out",cert_der])
        run([os.path.join(BT,"apksigner"),"sign","--key",key_der,"--cert",cert_der,"--out",OUT_APK,aligned])
    finally:
        for p in (key_der,cert_der):
            if os.path.exists(p): os.remove(p)
    r=run([os.path.join(BT,"apksigner"),"verify","--print-certs",OUT_APK]);assert EXPECT_CERT_SHA256 in r.stdout
    r=run([os.path.join(BT,"aapt2"),"dump","badging",OUT_APK]);first=r.stdout.splitlines()[0];print(first)
    assert "name='com.starlight.gba.muse.app'" in first and "versionCode='1902'" in first and "1.8.6★M34" in first
    with zipfile.ZipFile(OUT_APK) as z: out={n:z.read(n) for n in z.namelist()};names=z.namelist()
    assert len(names)==len(set(names)) and len(names)==len(base)
    sos=[n for n in base if n.endswith(".so")];assert len(sos)==8 and all(sha(out[n])==sha(base[n]) for n in sos);print("8 .so identical")
    for dex in ("classes.dex","classes2.dex","classes3.dex"): assert out[dex]==base[dex],dex
    print("dex identical (zero code change)")
    for bad in (b"AiCompanion",b"QuarkClient",b"CloudDriveActivity"):
        assert bad not in out["classes.dex"] and bad not in out["classes3.dex"]
    print("AI/Quark absent")
    replaced={n for n,_ in new_assets}
    assert all(out[n]!=base[n] for n in replaced);print("4 bgs replaced, differ from v32")
    print("BUILD OK",OUT_APK,os.path.getsize(OUT_APK),sha(open(OUT_APK,'rb').read()))
if __name__=="__main__": main()
