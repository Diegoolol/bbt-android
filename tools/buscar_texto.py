#!/usr/bin/env python3
"""Busca una frase en los archivos del juego, como texto normal y en UTF-16 (LE y BE).
Uso: tools/buscar_texto.py "frase exacta" """
import os, sys
frase = sys.argv[1]
raiz = os.path.expanduser("~/ref/bbt_game/GameData")
formas = {"utf-8": frase.encode("utf-8"), "utf-16-le": frase.encode("utf-16-le"),
          "utf-16-be": frase.encode("utf-16-be")}
encontrado = False
for carpeta, _, archivos in os.walk(raiz):
    for nombre in archivos:
        ruta = os.path.join(carpeta, nombre)
        try:
            datos = open(ruta, "rb").read()
        except OSError:
            continue
        for codif, patron in formas.items():
            pos = datos.find(patron)
            if pos >= 0:
                encontrado = True
                print(f"{os.path.relpath(ruta, raiz)}: en {codif}, posición {pos}")
if not encontrado:
    print("No se encontró en ningún archivo (puede que el texto esté comprimido).")
