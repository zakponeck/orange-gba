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
