#!/usr/bin/env bash
# Sube la versión de la app en android/app/build.gradle: versionCode + 1 y versionName según el tipo.
# Uso: tools/subir_version.sh [parche|menor|mayor]   (por defecto parche: 1.9.1 -> 1.9.2; menor: 1.10.0; mayor: 2.0.0)
# Escribe la versión nueva en la salida (última línea), para usarla en otros comandos: V=$(tools/subir_version.sh | tail -1)
set -e
GRADLE="$(dirname "$0")/../android/app/build.gradle"
python3 - "$GRADLE" "${1:-parche}" <<'PYEOF'
import re, sys
ruta, tipo = sys.argv[1], sys.argv[2]
s = open(ruta, encoding="utf-8").read()
mc = re.search(r"(versionCode\s+)(\d+)", s)
mn = re.search(r"(versionName\s+)(['\"])([^'\"]*)\2", s)
if not mc or not mn: sys.exit("No encontré versionCode/versionName en " + ruta)
partes = [int(x) for x in re.findall(r"\d+", mn.group(3))[:3]]
partes += [0] * (3 - len(partes))
if tipo == "mayor": partes = [partes[0] + 1, 0, 0]
elif tipo == "menor": partes = [partes[0], partes[1] + 1, 0]
elif tipo == "parche": partes[2] += 1
else: sys.exit("Tipo desconocido: " + tipo + " (parche, menor o mayor)")
nueva = ".".join(map(str, partes))
codigo = int(mc.group(2)) + 1
s = s[:mc.start()] + mc.group(1) + str(codigo) + s[mc.end():]
mn = re.search(r"(versionName\s+)(['\"])([^'\"]*)\2", s)
s = s[:mn.start()] + mn.group(1) + mn.group(2) + nueva + mn.group(2) + s[mn.end():]
open(ruta, "w", encoding="utf-8").write(s)
print(f"versionCode {codigo}, versionName {mn.group(3)} -> {nueva}", file=sys.stderr)
print(nueva)
PYEOF
