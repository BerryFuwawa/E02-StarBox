"""Build the unsigned E02 Starbox application from the public Android source tree."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
from copy import copy
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parent
module = root / "starbox"
windows = os.name == "nt"


def run(*cmd):
    subprocess.run(list(map(str, cmd)), cwd=root, check=True)


def make_stubs(sdk, java):
    api = sdk / "platforms/android-37.0/android.jar"
    if not api.is_file():
        api = sdk / "platforms/android-37/android.jar"
    with TemporaryDirectory() as folder:
        sources = sorted((root / "compile-only/flyme").rglob("*.java"))
        run(java / "javac", "-encoding", "UTF-8", "--release", "8", "-cp", api, "-d", folder, *sources)
        run(java / "jar", "cf", module / "flyme-api.jar", "-C", folder, ".")


def make_audio(ndk):
    host = "windows-x86_64" if windows else "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"
    llvm = ndk / "toolchains/llvm/prebuilt" / host
    output = module / "jniLibs/arm64-v8a/libstarbox_audio.so"
    run(llvm / "bin/clang", "--target=aarch64-linux-android28", "--sysroot=" + str(llvm / "sysroot"),
        "-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-fstack-protector-strong", "-D_FORTIFY_SOURCE=2",
        "-shared", "-fPIC", "-fvisibility=hidden", root / "native/starbox_audio.c", "-laaudio",
        "-Wl,-z,relro,-z,now", "-Wl,-z,max-page-size=16384", "-o", output)


def package(tools, output, reference):
    apk = module / "build/outputs/apk/local/starbox-local-unsigned.apk"
    remote = {"assets/frpc/arm/frpc", "assets/frpc/arm64/frpc"}
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as tmp:
        stage = Path(tmp) / "app.apk"
        with ZipFile(apk) as source, ZipFile(stage, "w") as dest:
            missing = remote - set(source.namelist())
            for info in source.infolist():
                if info.filename.startswith("assets/offline-mfi/") or info.filename.endswith((".pk8", ".p7b")):
                    raise SystemExit("Remove personal pairing files from the build inputs.")
                if info.filename == "META-INF/version-control-info.textproto":
                    continue
                entry = copy(info)
                if re.fullmatch(r"classes\d*\.dex", info.filename):
                    entry.compress_type = ZIP_DEFLATED
                dest.writestr(entry, source.read(info))
            if missing:
                if not reference:
                    raise SystemExit("Missing frpc assets. See docs/编译说明.md for the original v1.7.7 package.")
                with ZipFile(reference) as prior:
                    for name in sorted(missing):
                        dest.writestr(copy(prior.getinfo(name)), prior.read(name))
        run(tools / "zipalign", "-P", "16", "-f", "4", stage, output)
        run(tools / "zipalign", "-c", "-P", "16", "4", output)
    print("Unsigned APK:", output, output.stat().st_size, "bytes")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--offline", action="store_true")
    cli.add_argument("--gradle", default=str(root / ("gradlew.bat" if windows else "gradlew")))
    cli.add_argument("--workers", type=int, default=3)
    cli.add_argument("--frpc-source", type=Path, help="Original v1.7.7 release APK, only if both repository clients are unavailable")
    cli.add_argument("--output", type=Path, default=root / "dist/E02-Starbox-v1.8.0-unsigned.apk")
    args = cli.parse_args()
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    java = Path(os.environ["JAVA_HOME"]) / "bin"
    audio_ndk = Path(os.environ.get("STARBOX_AUDIO_NDK", sdk / "ndk/27.3.13750724"))
    make_stubs(sdk, java)
    make_audio(audio_ndk)
    run(args.gradle, "--console=plain", "--no-daemon", "--max-workers=" + str(args.workers),
        *(["--offline", "-x", "lintVitalLocal"] if args.offline else []), ":starbox:assembleLocal")
    package(sdk / "build-tools/36.0.0", args.output.resolve(), args.frpc_source)


if __name__ == "__main__":
    main()
