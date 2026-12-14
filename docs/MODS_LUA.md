# Mods para BBT Android

Un mod es una carpeta (o un `.zip` con esa carpeta) que se instala desde el lanzador, en **Mods**. Puede cambiar
archivos del juego, texturas, valores en memoria y añadir scripts Lua que reaccionan a lo que pasa en la partida.
Nada se escribe en la copia del juego: todo se aplica al arrancar, encima de ella.

> Los mods de la versión de PC (`.pak` cifrados en formato PKTB, como Unbound) **no son compatibles**: la versión de
> Xbox 360 usa otros formatos. Lo que hacen se puede rehacer con las herramientas de esta página, partiendo de tu
> propia copia de Xbox.

## Estructura

```
mi_mod/
├── mod.json          nombre, autor, versión, descripción y ajustes (obligatorio)
├── portada.png       imagen de la lista de mods (opcional)
├── GameData/...      archivos que sustituyen o añaden a los del juego (misma ruta)
├── texturas/         PNG de reemplazo por hash (renderizador nativo)
├── parches.json      valores en memoria
└── scripts/
    ├── main.lua      script principal (se carga si existe)
    └── otro.lua      módulos para require("otro")
```

- **Orden**: la lista del lanzador va de más a menos prioridad. Si dos mods tocan el mismo archivo, gana el de arriba.
  Con los scripts, el de más prioridad recibe cada evento el último (tiene la última palabra).
- Los cambios se aplican **la próxima vez que se abre el juego**.
- **Mods del lanzador** (en gris, siempre al final): los crea la propia app, como `pantalla_ancha_fondos` o "Mochila
  propia". No se pueden desactivar ni borrar desde la lista; se controlan desde sus ajustes.

## mod.json

```json
{
  "nombre": "Ejemplo Lua",
  "autor": "Curved",
  "version": "2",
  "descripcion": "Prueba del sistema de scripts: eventos y ajustes",
  "ajustes": [
    {"clave": "dar_cabeza", "nombre": "Dar cabeza al entrar", "tipo": "interruptor", "defecto": "true"},
    {"clave": "cabeza", "nombre": "Cabeza (bit)", "descripcion": "13-63",
     "tipo": "numero", "min": 13, "max": 63, "defecto": "33"},
    {"clave": "registro", "nombre": "Registrar en el log", "tipo": "opciones",
     "opciones": ["nada", "situaciones", "todo"], "defecto": "situaciones"}
  ]
}
```

### Ajustes

Si el mod declara `"ajustes"`, en la lista aparece el botón **⚙**. Tipos:

| Tipo | Control | Campos extra | Valor guardado |
|---|---|---|---|
| `interruptor` | interruptor | | `true` / `false` |
| `numero` | barra | `min`, `max` (enteros) | el número |
| `opciones` | botón que va rotando | `opciones`: lista de textos | el texto elegido |

Los valores se guardan en `files/mods_ajustes/<carpeta del mod>.txt` (`clave=valor`, una por línea) y el script los
lee con `bbt.ajuste(clave, defecto)`. Al borrar el mod se borra también ese archivo.

## Archivos del juego (capas)

Cualquier archivo dentro del mod, salvo `mod.json`, `portada.png`, `texturas/`, `parches.json` y `scripts/`, sustituye
al archivo del juego con la misma ruta (sin distinguir mayúsculas) o se añade si no existía. Por ejemplo,
`GameData/Textures/MS_Logo.xpr` reemplaza ese logo. Tienen que estar en el formato de **Xbox 360**.

## parches.json

Escribe valores en la memoria del juego al arrancar (al primer texto que dibuja, igual que los scripts):

```json
[
  {"dir": "0x82001234", "tipo": "u32", "valor": "0x00000001"},
  {"dir": "0x82005678", "tipo": "f32", "valor": "1.5"},
  {"dir": "0x82009ABC", "tipo": "bytes", "valor": "0A0B0C"}
]
```

Tipos: `u8`, `u16`, `u32`, `f32` (big-endian, como la consola) y `bytes` (hexadecimal). Solo se admiten **datos**
de la imagen del ejecutable (0x82000000–0x825B0000); se rechazan las direcciones del código (0x82170000–0x824D0000),
porque el código ya está recompilado y cambiar esos bytes no tendría efecto.

## Scripts Lua

Lua **5.4.7**. Cada mod tiene su propio estado de Lua, aislado de los demás. Se cargan cuando el juego dibuja su
**primer texto** (justo después de los logos del inicio), en el hilo del juego.

- Bibliotecas: `base`, `table`, `string`, `math`, `utf8`, `coroutine` y `require`. **No** hay `io` ni `os`, ni
  `dofile`/`loadfile`: un mod no puede tocar archivos ni procesos.
- `require("x")` carga `scripts/x.lua` del propio mod; no se pueden cargar bibliotecas nativas.
- `print(...)` escribe en el registro, igual que `bbt.log`.
- Si las funciones de un mod fallan **20 veces**, se desactivan hasta reiniciar el juego (queda escrito en el log).
- La API puede crecer: compruébala con `bbt.version_api` (ahora `1`).

### API `bbt`

| Función | Qué hace |
|---|---|
| `bbt.log(...)` | Escribe en el registro, con el nombre del mod delante |
| `bbt.al(evento, funcion)` | Registra una función para un evento (puede haber varias por evento) |
| `bbt.ajuste(clave, defecto)` | Valor elegido en ⚙, del mismo tipo que `defecto` (número, booleano o texto). Si no hay valor guardado, devuelve `defecto` |
| `bbt.fecha()` | Tabla `{anio, mes, dia, hora, minuto, dia_semana (0 = domingo), dia_anio}` con la hora local |
| `bbt.cabeza_especial(jugador, bit, texto)` | Da la cabeza especial `bit` (0–63) con la animación de desbloqueo del juego y `texto`. Solo funciona dentro de `jugador_conectado`. Devuelve `true` si la dio (si ya la tenía, `false`). Es permanente: queda en el progreso |
| `bbt.tiene_cabeza(jugador, bit)` | `true`/`false`, o `nil` si ahora no se puede saber |
| `bbt.leer_u8/u16/u32/f32(dir)` | Lee la memoria del juego (big-endian) |
| `bbt.escribir_u8/u16/u32/f32(dir, valor)` | Escribe en la memoria del juego |
| `bbt.mod` | Nombre de la carpeta del mod |
| `bbt.version_api` | Versión de la API |

Las cabezas especiales son los 64 fotogramas de `kSpecialFaceClip` (`LittleGuyAnims.baf`). El juego reparte por su
cuenta las 0–12; el port usa 16, 17, 18, 20, 21, 40, 52 y 62 para las temporadas y el resto en la rotación semanal.

### Eventos

| Evento | Argumentos | Cuándo |
|---|---|---|
| `inicio` | — | Una vez, al cargar los scripts |
| `jugador_conectado` | `jugador` (0–3) | Cuando el juego procesa a un jugador que acaba de entrar (al empezar y al unirse otro) |
| `situacion` | `nombre`, `numero`, `anterior` | Cambio de situación, cuando lleva 250 ms estable |
| `boton` | `jugador`, `boton`, `pulsado` | Cada vez que un botón cambia (pulsar o soltar), con mando o táctil |
| `sonido` | `numero`, `nombre`, `volumen` | Cada sonido que reproduce el juego |

Situaciones (`nombre` / `numero`): `partida` 0, `menu` 1, `pausa` 2, `personalizacion` 3, `cinematica` 4, `titulo` 5,
`sin_controles` 6, `editor` 7, `menu_principal` 8, `sala_lan` 9, `sala_lan_invitado` 10, `lista_lan` 11,
`resultados` 12. La primera vez, `anterior` es `""`.

Botones: `a b x y lb rb lt rt start back arriba abajo izquierda derecha ls rs` (`lt`/`rt` cuentan como pulsados a
partir de la mitad del recorrido).

## Ejemplos

Cabeza especial al entrar, con ajustes:

```lua
bbt.al("jugador_conectado", function(jugador)
  if not bbt.ajuste("dar_cabeza", true) then return end
  local bit = bbt.ajuste("cabeza", 33)
  if bbt.cabeza_especial(jugador, bit, "Regalo de Lua") then bbt.log("Cabeza", bit, "entregada") end
end)
```

Una cabeza solo los viernes 13:

```lua
bbt.al("jugador_conectado", function(jugador)
  local f = bbt.fecha()
  if f.dia == 13 and f.dia_semana == 5 then bbt.cabeza_especial(jugador, 57, "Viernes 13") end
end)
```

Registrar las situaciones y los botones:

```lua
bbt.al("situacion", function(nombre, numero, anterior) bbt.log("Situación:", anterior, "->", nombre) end)
bbt.al("boton", function(jugador, boton, pulsado)
  if pulsado then bbt.log("Jugador", jugador, "pulsó", boton) end
end)
```

## Probar y depurar

1. Comprime la carpeta (con `mod.json` en la raíz del zip) e instálala en **Mods**.
2. Abre el juego hasta el menú y ciérralo.
3. Mira el registro:

```bash
F=/sdcard/Android/data/com.bbt.recomp/files; L=$F/data/bbt/logs
adb shell "grep -h 'BBT Lua' $L/*.log" | tail -40
```

Cada mod con script escribe `cargado` al empezar; los errores salen como `error en '<evento>'`. Si copias archivos
con `adb` dentro de la carpeta de la app, dales permiso después (`adb shell chmod -R a+rwX <carpeta>`): los creados
por `adb` no los puede modificar la app.

## Pendiente

- Hooks sobre funciones del juego desde Lua (`bbt.antes` / `bbt.despues`, con una lista de funciones permitidas).
- Eventos de entrar y salir de un nivel.
- Mods de contenido al estilo de los de PC (capítulos nuevos, más colores), idealmente junto con modders de PC.
