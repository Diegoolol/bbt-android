#!/usr/bin/env python3
"""Descarga el registro del teléfono, extrae las muestras del perfilador interno (líneas "BBT perf")
y traduce las direcciones a nombres de funciones.
Uso: tools/traducir_perfil.py NOMBRE   ->  guarda NOMBRE.txt en la carpeta del escritorio."""
import os, re, subprocess, sys, glob, shutil
from functools import lru_cache

nombre = sys.argv[1] if len(sys.argv) > 1 else "perfil"
destino = f"/mnt/c/Users/Diego/Desktop/bbtxb360/{nombre}.txt"
ndk = os.path.expanduser("~/android-sdk/ndk/28.2.13676358")
a2l = f"{ndk}/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-addr2line"
libs = os.path.expanduser("~/ref/bbt-android/android/app/build/intermediates/merged_native_libs/"
                          "release/mergeReleaseNativeLibs/out/lib/arm64-v8a")
logs = os.path.expanduser("~/ref/bbt-android/logs_tel")

# 1) Descargar los registros del teléfono.
shutil.rmtree(logs, ignore_errors=True)
os.makedirs(logs)
subprocess.run(["adb", "pull", "/sdcard/Android/data/com.bbt.recomp/files/", logs],
               stdout=subprocess.DEVNULL, check=True)
registros = sorted(glob.glob(f"{logs}/**/*.log", recursive=True), key=os.path.getmtime)
if not registros:
    sys.exit("No se encontró ningún registro en el teléfono.")
lineas = [l for l in open(registros[-1], errors="replace") if "BBT perf" in l]
if not lineas:
    sys.exit("El registro no tiene muestras del perfilador (¿estaba --bbt_profile_seconds en args.txt?).")

# 2) Traducir direcciones de las bibliotecas a nombres de funciones.
@lru_cache(maxsize=None)
def funcion(lib, off):
    ruta = os.path.join(libs, lib)
    if not os.path.exists(ruta):
        return f"{lib}+0x{off}"
    out = subprocess.run([a2l, "-f", "-C", "-e", ruta, "0x" + off],
                         capture_output=True, text=True).stdout.split("\n")
    f = out[0] if out and out[0] and out[0] != "??" else f"{lib}+0x{off}"
    return re.sub(r"\(.*", "", f)[:60]

with open(destino, "w") as salida:
    for l in lineas:
        texto = l.split("BBT perf", 1)[1].rstrip()
        salida.write(re.sub(r"(\S+\.so)\+0x([0-9a-f]+)",
                            lambda m: funcion(m.group(1), m.group(2)), texto) + "\n")
print(f"{len(lineas)} líneas traducidas en {destino}")
