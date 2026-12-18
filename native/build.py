"""Rebuild Chroma's JNI library with Android NDK r27d and the included LibRaw source."""
import concurrent.futures, hashlib, os, platform, re, subprocess, tarfile
from pathlib import Path

app = Path(__file__).resolve().parents[1]
build = app / "build/native"
source = build / "LibRaw-0.22.2"
archive = app / "assets/licenses/LibRaw-0.22.2.tar.gz"
ndk = Path(os.environ["ANDROID_NDK_HOME"])
host = "darwin-x86_64" if platform.system() == "Darwin" else "linux-x86_64"
tools = ndk / "toolchains/llvm/prebuilt" / host / "bin"
targets = {"arm64-v8a":"aarch64-linux-android","armeabi-v7a":"armv7a-linux-androideabi","x86_64":"x86_64-linux-android","x86":"i686-linux-android"}
if hashlib.sha256(archive.read_bytes()).hexdigest() != "de86b035655accff8d4010f1a221fdf50d353cb7b1422ba26f14a0db92612cfa":
    raise SystemExit("LibRaw source checksum mismatch")
build.mkdir(parents=True,exist_ok=True)
if not source.exists():
    with tarfile.open(archive) as tar:
        # Only extract the pinned archive after checking its digest above.
        if hasattr(tarfile, "data_filter"):
            tar.extractall(build, filter="data")
        else:
            tar.extractall(build)
manifest = (source / "Makefile.am").read_text().split("lib_libraw_a_SOURCES =",1)[1].split("\n\n",1)[0]
sources = [source / s for s in re.findall(r"src/[\w/]+\.cpp",manifest)] + [app / "native/developer.cpp"]
for abi,target in targets.items():
    cc = tools / (target+"30-clang++")
    obj = build / abi
    obj.mkdir(exist_ok=True)
    flags = ["-std=c++17","-O2","-fPIC","-fvisibility=hidden","-ffunction-sections","-fdata-sections","-DUSE_ZLIB","-DNO_JASPER","-I"+str(source)]
    def compile_file(src):
        out = obj / (src.stem+".o")
        inputs = [src, Path(__file__)]
        if src.name=="developer.cpp":
            inputs.extend((app / "native").glob("*.h"))
        if not out.exists() or out.stat().st_mtime < max(p.stat().st_mtime for p in inputs):
            subprocess.run([cc,*flags,"-c",src,"-o",out],check=True)
        return out
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        objects = list(pool.map(compile_file,sources))
    lib = app / "build/lib" / abi / "libchromaraw.so"
    lib.parent.mkdir(parents=True,exist_ok=True)
    if not lib.exists() or any(o.stat().st_mtime>lib.stat().st_mtime for o in objects):
        subprocess.run([cc,"-shared","-static-libstdc++","-Wl,-z,max-page-size=16384","-Wl,--gc-sections","-Wl,--exclude-libs,ALL","-Wl,-soname,libchromaraw.so",*objects,"-ljnigraphics","-lz","-lm","-o",lib],check=True)
        subprocess.run([tools/"llvm-strip",lib],check=True)
