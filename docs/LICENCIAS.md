# Licencias

## mGBA (núcleo de emulación)
- Proyecto: mGBA, de Jeffrey Pfau (endrift) y contribuidores.
- Fuente usada: https://github.com/libretro/mgba, commit 0756cfb071bf1031b60777cfa02efa360a015c32
- Licencia: Mozilla Public License 2.0 (MPL-2.0). Texto completo en el archivo
  LICENSE de ese repositorio y en `assets/LICENSE-mGBA.txt` dentro del APK.
- Orange GBA no modifica el código de mGBA: lo compila tal cual como núcleo
  libretro (`libmgba.so`) y lo carga desde su propio puente. Conforme a la
  MPL-2.0, el código fuente del núcleo está disponible en la liga de arriba.

## Orange GBA (interfaz y puente)
Código propio de Brandon Alberto Mendoza Morales (zakponeck). La API libretro
usada por el puente es la interfaz pública documentada del proyecto libretro.

## Importación 7z/RAR (desde 1.15)
- Apache Commons Compress 1.28.0, Commons Lang 3.18.0, Commons IO 2.20.0 y
  Commons Codec 1.19.0 — Apache License 2.0 (`assets/licenses/Apache-2.0.txt`).
- XZ for Java 1.10 — 0BSD (`assets/licenses/XZ-0BSD.txt`).
- SLF4J API 2.0.17 — MIT (`assets/licenses/SLF4J-MIT.txt`).
- Junrar 8.1.2 — licencia UnRAR (`assets/licenses/Junrar-UnRAR.txt`); se usa
  solo para extraer RAR, nunca para crear archivos RAR.

- LuaJ 3.0.1 — licencia MIT (`assets/licenses/LuaJ-MIT.txt`); scripts Lua en caja de arena.
