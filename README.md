# 🍊 Orange GBA

Emulador de Game Boy Advance / Game Boy / Game Boy Color para Android, creado por
**Brandon Alberto Mendoza Morales (zakponeck)** · vargvikernes05@gmail.com.

Interfaz propia con personalización:

- **Biblioteca con carátulas**: cuadrícula, cuadrícula grande o lista. Portada
  generada automática por juego y **carátula propia** desde tus imágenes
  (mantén presionado un juego → Cambiar carátula).
- **Estilos de botones únicos**: Clásico naranja, Cristal, Neón, Retro gris,
  Burbuja y Minimalista, con opacidad y tamaño ajustables y vibración.
- **Temas**: Naranja, Oscuro, AMOLED, Azul, Morado y Verde.
- Guardado de partida (.sav) automático, **estado automático al salir/cerrar
  con carga automática al abrir**, 3 ranuras de estados, avance rápido
  x1/x2/x4/x8, pausa, reinicio, sonido estéreo y controles multi-touch.
- **Consola para juegos GB/GBC** elegible: automática, Game Boy, Game Boy
  Color, Game Boy Advance o Super Game Boy.
- **Multijugador local (cable link)**: pantalla dividida en el mismo teléfono,
  dos instancias unidas por los drivers lockstep de mGBA (GBA y GB/GBC),
  controles táctiles para ambos y soporte de dos mandos.
- **Multijugador WiFi y Bluetooth**: dos teléfonos en la misma red local o
  emparejados por Bluetooth, cada quien con su pantalla y su guardado;
  descubrimiento automático de partidas WiFi o IP manual.

## Novedades 1.45 (vistas Sin jugar y Con partida)

- **🆕 Sin jugar** y **💾 Con partida** en la fila de filtros de la biblioteca y en ☰ → BIBLIOTECA: encuentra de un toque los juegos que aún no pruebas entre tus 196, o solo los que ya tienen partida `.sav` guardada.
- **🔥 Más jugados corregido**: antes mostraba también los nunca jugados (solo ordenaba); ahora filtra solo juegos jugados de verdad (veces, tiempo o fecha registrada).
- El subtítulo nombra la vista activa (p. ej. «196 juegos · Sin jugar · mostrando …») y cada vista vacía explica cómo salir; 🎲 azar y búsqueda siguen trabajando sobre la vista actual. La comprobación de `.sav` solo se hace en «Con partida», sin tocar disco en las demás vistas.
- Pruebas JVM nuevas para las 6 vistas. Sin juegos ni BIOS, créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Misma firma, instala encima. Compilado/publicado no es probado en teléfono.

## Novedades 1.44 (controles horizontales sin encimarse)

- **Horizontal corregido**: los radios ahora se escalan según el panel lateral (~20% del ancho) y el alto de pantalla, en vez de fijos de 30-38dp. La cruceta ya no se encima, A/B y L/R/A+B caben en su panel y SELECT/START quedan totalmente dentro, con margen abajo.
- **Centros repartidos por panel**: izquierda L, L+R, cruceta/palanca y SELECT; derecha R, A+B, A, B y START, entre la barra superior (⏸/↶/☰) y el borde inferior. Aunque el tamaño guardado sea grande, en horizontal ningún botón pasa de su radio escalado al panel.
- Al actualizar, el layout horizontal guardado se restablece **una vez** para recibir el arreglo; vertical, tamaños y botones ocultos se conservan. Vertical revisado: sin cambios. Misma firma, instala encima. Compilado/publicado no es probado en teléfono.

## Novedades 1.43 (leer ROM desde su archivo original)

- **Cristales y descargas «(1)» ya abren**: las referencias `file://` del escaneo se leen directo por ruta; si Android bloquea una descarga de otra app, se rescata la misma ROM por variantes de nombre y MediaStore, y si aún así no se puede, al tocar Jugar Orange ofrece **elegir el archivo** con el selector del sistema y guarda ese permiso (partida/estados intactos).
- **Escaneo honesto**: ya no crea referencias a ROMs visibles pero ilegibles; avisa conceder «Acceso a todos los archivos» o agregarlas con el selector. Misma firma, instala encima. Compilado/publicado no es probado en teléfono.

## Novedades 1.42 (pulido: doble toque, insets y drawer)

- **Sin menús dobles**: doble toque rápido ya no abre dos veces el menú ☰ del juego, los menús de multijugador local/WiFi/internet, Ajustes, Liberar espacio, Estadísticas, Logros, Multijugador ni el menú de un juego; tampoco abre dos selectores de ROM/carpeta ni **dos emuladores** al tocar dos veces una tarjeta.
- **Controles fuera de las barras del sistema**: SELECT/START y cualquier botón movido a mano quedan dentro del área segura (barra de navegación por botones/gestos y notch), en vertical y horizontal.
- **Editar controles restaura la pausa**: al terminar con ☰ o con Atrás, el juego vuelve a como estaba antes de editar (antes quedaba pausado por el menú o se despausaba siempre con Atrás).
- **Barra lateral siempre al día**: al abrir ☰ se reconstruye con el juego reciente, filtro, carpetas, colección/etiqueta/orden/sistema actuales (antes quedaban los de la primera apertura).
- **ZIP sin duplicar más seguro**: el temporal multijugador se escribe atómico y Liberar espacio/el arranque ya no lo borran mientras se usa; se borra al salir del multijugador. Sin juegos ni BIOS, créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Misma firma, instala encima. Compilado/publicado no es probado en teléfono.

## Novedades 1.41 (resolución de presentación)

- **🖥 Resolución de presentación** en Ajustes → 📺 Pantalla y en ☰ del juego: **Original · píxel perfecto (sin suavizar)**, **480p suave**, **720p suave** y **1080p suave** (bilineal), guardada y aplicada al juego al momento, también en pausa.
- Honesto: el núcleo mGBA sigue dibujando en su resolución nativa (**GBA 240×160, GB/GBC 160×144**). 480p/720p/1080p solo reescalan esa imagen ya dibujada con suavizado bilineal en un cuadro reutilizado (720×480, 1080×720 o 1620×1080 en GBA; ancho proporcional en GB/SGB): se ve más suave, **no es render interno HD** ni agrega detalle. 1080p usa más batería; por defecto queda Original, como antes.
- Se mantiene todo lo anterior: ZIP sin duplicar, estilos/colores/formas/palanca, ocultar/mostrar botón por botón, ↺ Reiniciar juego con confirmación y créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Misma firma, instala encima. Compilado/publicado no es probado en teléfono.

## Novedades 1.40 (ocultar botón por botón)

- **👁 Ocultar / mostrar botón por botón** en ☰ → Controles: lista con palomita = visible para cruceta (cada dirección), A, B, L, R, SELECT, START, macros A+B/L+R y 🕹 palanca cuando aplican, más la 📸 Captura de arriba. ☰ no se puede ocultar, es la vía para volver.
- **En ✋ Mover y redimensionar botones**: un toque corto sobre un botón abre **🙈 Ocultar este botón**; arrastrar sigue moviendo y pellizcar sigue cambiando su tamaño. El botón oculto se ve ahí como **fantasma punteado «OCULTO»**: tócalo para **👁 Mostrar este botón** (también se puede arrastrar/redimensionar oculto).
- Ocultar **no borra**: el botón conserva posición y tamaño exactos, en el juego no se dibuja ni recibe toques, y se guarda por orientación (vertical/horizontal por separado) y por juego si el perfil por juego está activado; la 📸 se oculta en general. Por defecto todo visible, como antes.
- Restablecer controles (esta orientación, todos, o en Ajustes) también vuelve a mostrar los ocultos. Misma firma, instala encima conservando biblioteca, partidas y estados. Créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Compilado/publicado no es probado en teléfono.

## Novedades 1.39 (controles y captura)

- **Más estilos de controles**: GBA original índigo, DS plata y Redondos NES+SNES, además de los 6 anteriores; **8 colores** y **5 formas** (redonda, cuadrada redondeada, cuadrada, píldora) en Ajustes y en ☰ → Controles.
- **🕹 Palanca analógica**: apagada, reemplaza la cruceta o extra junto a ella; mueve la cruceta en **8 direcciones** con zona muerta y diagonales, se tiñe con estilo/color y se mueve/redimensiona en Editar controles por orientación/perfil. GBA no tiene analógico real.
- **📸 Captura visible arriba**: un toque guarda PNG en Imágenes/OrangeGBA; mantener presionado captura y comparte.
- **🧹 Liberar espacio más claro**: muestra referencias, copias internas en datos y temporales en caché por separado.
- Misma firma, instala encima conservando biblioteca, partidas y estados. Créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Compilado/publicado no es probado en teléfono.

## Novedades 1.38 (ZIP sin duplicar)

- **ZIP sin extraer ni duplicar**: agregar o escanear ZIP/7z/RAR y ROMs sueltas ya no copia los juegos a los datos de la app. La biblioteca guarda una referencia ligera (cientos de bytes) a tu archivo original y al jugar se lee solo ese juego a memoria, como My Boy/DraStic. El ZIP se indexa por su directorio central, sin descomprimirlo al escanear.
- **🧹 Liberar espacio · ZIP sin duplicar** en ☰: borra temporales y reescanea carpetas/teléfono/SD; cada copia interna antigua que coincida con su original (tamaño y CRC) se convierte en referencia y libera su espacio, sin tocar originales, partidas ni estados. Al actualizar, un escaneo de migración lo intenta una vez si ya hay permiso.
- Estadísticas e información distinguen referencias sin duplicar de copias internas y cuánto ocupan estas en datos de la app. Multijugador usa un único temporal en caché y lo borra al salir; la partida normal no crea temporal.
- Misma firma, instala encima conservando biblioteca, partidas y estados. Créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Compilado/publicado no es probado en teléfono.

## Novedades 1.37 (pulido)

- **Acciones rápidas visibles en la cabecera**: 🔎 buscar (abre ☰ con el buscador listo para escribir), 🎲 juego al azar de la vista actual y ▶ continuar el último juego, sin abrir el menú lateral ni tapar portadas.
- **Menú lateral deslizable de verdad**: desliza → desde el borde izquierdo para abrir ☰ y ← para cerrarlo, además del botón, ✕, tocar fuera y Atrás. El gesto exige borde y recorrido horizontal, así no roba el desplazamiento de la biblioteca.
- **Pausa y velocidad visibles en juego**: botones ⏸/▶ y velocidad (x0.25–x8) arriba junto a ↶ y ☰, sincronizados si pausas o cambias velocidad desde el menú; pausar suelta los botones táctiles.
- Título del menú en juego con el nombre legible del juego (no el nombre de archivo) y tarjetas de biblioteca con borde sutil.
- Pruebas JVM nuevas para el gesto del menú lateral. Misma firma, instala encima conservando biblioteca, partidas y estados. Créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Compilado/publicado no es probado en teléfono.

## Novedades 1.36 (pulido)

- **🎲 Juego al azar · vista actual** en la barra lateral ☰ → JUGAR: elige solo entre los juegos visibles con la búsqueda, sistema, colección, etiqueta y vista actuales; si la vista está vacía explica cómo salir del filtro.
- **✕ Limpiar búsqueda y filtros** visible en ☰ cuando hay filtros activos y también como botón principal si la vista queda vacía habiendo juegos: vuelve a «Todos» sin tocar orden, vista, favoritos, partidas ni estados.
- El botón del buscador cambia al momento entre 🔎 y ✕ mientras escribes, sin reconstruir la pantalla ni perder foco/teclado; el subtítulo avisa cuando hay filtros activos.
- **Estadísticas completas**: juegos por sistema GBA/GBC/GB/SGB, favoritos, nunca jugados, tamaño total de ROMs importadas, partidas .sav, estados manuales y automáticos, además de tiempo, partidas, racha y más jugados.
- Pruebas JVM nuevas para filtros, azar acotado y tamaños legibles. Misma firma, instala encima conservando biblioteca, partidas y estados. Créditos zakponeck + vargvikernes05@gmail.com, núcleo mGBA MPL-2.0. Sin juegos ni BIOS. Compilado/publicado no es probado en teléfono.

## Novedades 1.35

- Auditoría de código aplicada: `orange_bridge.c` incluye `stdio.h` (usaba `FILE` sin declararlo).
- Editor de partida .sav: el respaldo `.bak` ahora guarda la partida ANTES de editar (antes guardaba ya editada); igual en reparación Pokémon.
- WebDAV endurecido: solo `https://` y contraseña cifrada con AndroidKeyStore, con migración y borrado de la copia en texto plano.
- Respaldos unificados: todas las rutas (WebDAV, Dropbox/OneDrive, compartir, versiones locales, exportar/importar) incluyen partidas, estados, carátulas, notas y scripts Lua, sin temporales.
- Multijugador: paquetes de entradas validados (cuadro/conteo/bytes) antes de tocar el anillo; basura de red ya no cuenta como "sigue conectado".
- Pruebas JVM ampliadas (respaldo, paquetes, política de respaldo) y mejoras de seguridad/multijugador de Claude integradas. Créditos zakponeck + vargvikernes05@gmail.com. Sin juegos ni BIOS.

## Novedades 1.34

- Buscar actualización en Ajustes → Compatibilidad (GitHub Releases, solo al tocar, abre la descarga oficial).
- Editar trucos ya no reactiva los desactivados (`!off` se conserva).
- Audio viejo ya no suena al volver de segundo plano (pause+flush).
- Mando Bluetooth/USB desconectado con botón apretado ya no deja botones pegados; cierre seguro del núcleo.
- Créditos zakponeck + vargvikernes05@gmail.com. Sin juegos ni BIOS.

## Novedades 1.33

- **🔊 Audio y compatibilidad** en Ajustes: filtro de audio suave tipo consola real, optimización de bucles inactivos (equilibrada, más velocidad o máxima compatibilidad), bordes de Super Game Boy y permitir/bloquear direcciones opuestas a la vez.
- Restaurar respaldo (EXTRAS) ahora es atómico y con tope de 64 MB por archivo: un ZIP cortado o malicioso no deja partidas a medias.
- Restaurar/importar respaldo ya no anuncia éxito a medias: si una entrada falla, el ZIP se corta o no trae nada válido, avisa error y no toca lo actual; antes de bajar de nube/carpeta exige guardar la versión local previa.
- Multitáctil: al levantar un dedo su botón se suelta al instante (antes podía quedar pegado si el otro dedo estaba quieto); abrir el menú o perder foco también suelta todos los botones.
- Pausa (menú o doble toque) calla el audio encolado al instante y al continuar no se oye audio viejo; si el audio no puede iniciar, el juego sigue sin sonido en vez de cerrarse.
- Guardado rápido, notas, script Lua y guía importada solo dicen «guardado» si de verdad se escribió; las escrituras atómicas ya no destruyen el archivo anterior si el renombrado falla.

## Novedades 1.32

- **↺ Reiniciar juego visible arriba** en el menú en juego, justo tras
  Guardar/Cargar estado, con confirmación: conserva tu partida (.sav) y
  tus estados guardados; el progreso no guardado se pierde. Reinicia sin
  cerrar la app y limpia rewind y botones presionados.

## Novedades 1.31 (pulido)

- **Arranque más ligero**: la barra lateral (30+ botones) se construye al
  abrirla por primera vez, no al iniciar; y ya no se refresca la biblioteca
  dos veces seguidas al abrir (buildUi + onResume).
- **Biblioteca fluida con 196 juegos**: búsqueda en vivo con texto
  normalizado en caché por juego, celdas recicladas sin reasignar listeners
  ni leer preferencias en cada desplazamiento.
- **Táctiles de 48 dp**: ☰, ✕, 🔎, el ⋮ de cada tarjeta, buscador y botones
  de biblioteca vacía cumplen el mínimo de 48×48 dp.
- **Barra lateral compacta**: 260 dp máximo (74 % en pantallas chicas),
  cerrada no tapa ninguna portada, con sección EXTRAS y créditos
  zakponeck · vargvikernes05@gmail.com.
- **Diálogo de progreso Orange propio** al buscar portadas online en lote
  (antes era el ProgressDialog de sistema); resto de diálogos con tema
  Orange e insets completos como en 1.30.
- Núcleo mGBA (MPL-2.0) acreditado, sin tocar gameplay. Sin juegos ni BIOS.

## Novedades 1.30 (pulido)

- **Biblioteca fluida con muchos juegos**: las celdas ya no tocan disco al
  desplazar (metadatos de portada en caché), el orden se calcula una vez por
  juego y la búsqueda en vivo refiltra sin recalcular estados/.sav.
- **Arranque y batería**: tema propio Orange desde el primer instante (sin
  pantalla negra), hilos de portadas que mueren en reposo, escaneo de
  portadas faltantes fuera del hilo principal y sin repetirse en cada
  refresco, y sin hilo de nube si la nube automática está desactivada.
- **Diálogos con identidad Orange** en todas las pantallas (fondo cálido,
  acento naranja, texto blanco): nada de aspecto de Ajustes de Android.
- **Insets completos**: biblioteca y barra lateral respetan barra de estado,
  gestos, navegación y notch en vertical y horizontal.
- **Texto completo**: menú lateral en 2 líneas con objetivos de 48 dp y
  subtítulo de biblioteca en 2 líneas; sección EXTRAS visible en la sidebar.
- Créditos: zakponeck · vargvikernes05@gmail.com; núcleo mGBA (MPL-2.0).
  Sin juegos ni BIOS incluidos.

## Novedades 1.29

- **Sidebar con sección EXTRAS visible**: portadas online, RetroAchievements,
  link internet 3-4, skins/carcasa 3D y OCR interno se encuentran en el menú
  lateral ☰ sin tapar la biblioteca ni las portadas.
- **Portadas online para todos (solo al tocar)**: ☰ → EXTRAS → «Portadas
  online para todos» busca en libretro-thumbnails la portada de cada juego
  con progreso y cancelación; solo reemplaza si encuentra una online y avisa
  cuántas encontró. Nunca se descarga nada solo: el interruptor automático
  sigue apagado por defecto y la búsqueda por juego (⋮) se conserva.
- Se conserva todo lo de 1.28: link internet 3-4 con código de sala,
  RetroAchievements con aviso local (sin desbloqueo en servidor, exige
  rcheevos oficial), OCR interno ML Kit, skins 3D y barra lateral.
- Créditos: Brandon Alberto Mendoza Morales (zakponeck),
  vargvikernes05@gmail.com y núcleo mGBA de Jeffrey Pfau (endrift)
  acreditado, MPL-2.0. Sin juegos ni BIOS.

## Novedades 1.28

- **Importar ROM/ZIP ya se ve**: al importar (ZIP, 7z, RAR o ROM suelta) la
  biblioteca cambia sola a «Todos», limpia búsqueda y filtros de sistema,
  colección y etiqueta (Recientes ocultaba las nunca jugadas), avisa con el
  nombre si es nueva o si ya existía, y desplaza/resalta la ROM importada.
- **Diseño compacto premium**: biblioteca arriba, sin filas de menú tapando
  las portadas; todo el menú (buscar, filtros, continuar, escaneo,
  multijugador, WiFi, Tercera ronda, logros, estadísticas y ajustes) vive
  en la barra lateral deslizable (☰), que se cierra al elegir, con ✕,
  tocando fuera o con Atrás. Botones neutros translúcidos, sin cuadros
  naranjas ni botones enormes.
- **Link internet 3-4 jugadores GBA** con código de sala (anfitrión relay),
  además del netplay de 2 jugadores.
- **Nube directa Dropbox/OneDrive** con tu propio Client ID OAuth gratuito
  (PKCE, tokens cifrados en el teléfono; sin contraseñas de nube). Drive
  sigue por carpeta del sistema. WebDAV y Sender se conservan.
- **OCR interno ML Kit** en el juego: el modelo se descarga una vez por
  Google Play Services y luego funciona offline; Google Lens de respaldo.
- **RetroAchievements corregido**: progreso/puntos/hardcore del juego y
  vigilancia de memoria con el mapa físico RA (IWRAM/EWRAM/SRAM); aviso
  local, sin desbloqueo en servidor (exige rcheevos oficial).
- **Skins 3D** pseudo-3D (Orange cristal, Neón carbono, Retro crema) con
  relieve, brillo, sombras, tornillos y rejilla de bocina, más relleno
  «3D cristal».
- Créditos: Brandon Alberto Mendoza Morales (zakponeck),
  vargvikernes05@gmail.com y núcleo mGBA de Jeffrey Pfau (endrift)
  acreditado, MPL-2.0. Sin juegos ni BIOS.

## Novedades 1.27 (pulido)

- **Búsqueda en vivo** en la biblioteca (300 ms tras dejar de escribir, sin
  perder foco ni teclado) y teclado que ya no tapa la última fila
  (insets de teclado + `adjustResize`).
- **Ajustes con tema propio Orange**: fondo y acento del tema elegido en
  Ajustes, listas de opciones, turbo, búsqueda y compatibilidad; nada de
  aspecto de Ajustes de Android. Opciones de 52 dp con texto completo en
  2 líneas y marca en la elegida. Créditos en Ajustes: Brandon Alberto
  Mendoza Morales (zakponeck), vargvikernes05@gmail.com y núcleo mGBA de
  Jeffrey Pfau (endrift) acreditado, MPL-2.0. Sin juegos ni BIOS.
- **Multijugador**: etiquetas de jugador/red en 2 líneas, botones
  SELECT/START más anchos y legibles, menú de 52 dp y área segura
  (notch/barras) también en pantalla dividida.
- **Fluidez/batería**: rumble revisado cada 4 frames, celdas de biblioteca
  sin reasignar tamaño al desplazar, temporizador de Tercera ronda cada
  segundo y pausado en segundo plano; girar en Tercera ronda ya no borra
  lo escrito. Android 7+ sin `java.time`, APK universal.

## Novedades 1.26 (cuarta ronda)

- **Link 3-4 jugadores GBA** en el mismo teléfono (cuadrícula 2x2, guardados
  .p2/.p3/.p4.sav, hasta 4 mandos). GB/GBC sigue máximo 2 por hardware.
- **Game Boy Printer**: driver oficial de mGBA; imprimir desde el juego GB/GBC
  guarda PNG en Imágenes/OrangeGBA.
- **e-Reader GBA**: encola cartas .raw/.bin o escanea imagen de carta con el
  escáner de mGBA (☰ → Escanear carta). Sin cartas incluidas.
- **Scripts Lua** reales (LuaJ 3.0.1 MIT, Lua 5.2, caja de arena sin
  archivos/internet): editor por juego en Tercera ronda y ejecución en el
  juego ☰ controlando botones y leyendo RAM (`orange.press/tap/wait/peek`).
- **OCR de pantalla**: captura ampliada a Google Lens/app OCR instalada y
  traductor offline para pegar el texto. Sin modelo OCR interno.
- **RetroAchievements en el juego**: identificación por hash, lista de logros
  y vigilancia de memoria con aviso local de condiciones simples. No
  desbloquea en el servidor RA (exige rcheevos en el núcleo).
- **Nube automática**: subida WebDAV al abrir (máx. 1 vez/hora, activable),
  guías OAuth Drive/Dropbox/OneDrive; directos requieren tu registro gratuito.

## Novedades 1.25

- **Pulido**: los créditos en Ajustes muestran la versión real instalada
  (leída del sistema, nunca queda vieja) de Brandon Alberto Mendoza
  Morales (zakponeck), contacto vargvikernes05@gmail.com; al cerrar la
  biblioteca se libera la caché de carátulas además de detener sus hilos.

## Novedades 1.24

- **Android 7 sin cierre al abrir juegos**: fusionado el PR #1;
  `java.time.LocalDate` (API 26) se reemplaza por cálculo propio de día
  local, comprobado en pruebas JVM. Abrir un juego y ver estadísticas ya
  no cierran en Android 7.0/7.1.
- **APK más ligero y arranque más rápido**: recorte R8 sin ofuscar del
  código no usado de las librerías de importación (7z/RAR/XZ); el dex baja
  de ~3.4 MB a ~0.7 MB y desaparecen referencias a APIs nuevas de métodos
  no usados. Puentes nativos con secciones, visibilidad oculta,
  `--gc-sections` y strip en las 4 arquitecturas.
- **Compatibilidad declarada**: pantalla vertical/horizontal, cámara y
  brújula opcionales en el manifiesto (TV/Chromebook/tablet no quedan
  fuera); Ajustes → Compatibilidad muestra proceso 32/64 bits y tamaño de
  página de memoria (4/16 KB).
- **Créditos en Ajustes**: zakponeck, vargvikernes05@gmail.com y núcleo
  mGBA de Jeffrey Pfau (endrift) acreditado, MPL-2.0. Sin juegos ni BIOS.
- Límite honesto: importar RAR5 en Android 7 sigue limitado por Junrar
  (usa `java.time`/`java.nio.file`, API 26); ZIP y 7z no dependen de eso.

## Novedades 1.23 (pulido)

- **Biblioteca más fluida**: datos de cada tarjeta cacheados al desplazar,
  solo se repinta la vista visible, IDs estables, desplazamiento rápido y
  cuadrícula grande adaptable a horizontal/tablet/plegable (ya no fuerza
  2 columnas). Al girar se conserva lo escrito en búsqueda.
- **Batería/memoria**: cola de carátulas acotada y generación de portadas
  faltantes en lotes de 32 por apertura, sin cientos de PNG/peticiones de
  golpe en bibliotecas enormes.
- **Controles 48 dp**: ningún botón táctil baja de 48 dp de alto aunque se
  pida tamaño chico (salvo pantalla demasiado pequeña), sin perder mover,
  pellizcar, perfiles ni el límite anti-recorte. La ayuda del editor cabe
  completa en pantallas estrechas con fondo legible.
- **Texto e insets**: chips/título/subtítulo con líneas y espaciado legibles,
  objetivos mínimos de 48 dp y menú/FPS del juego fuera de notch y barras
  al girar. Perfil de rendimiento revisado cada 10 s en vez de cada segundo.
- Sobre la v1.22 universal (arm64/armeabi-v7a/x86_64/x86, Android 7+).
  Núcleo mGBA de Jeffrey Pfau (endrift) acreditado, MPL-2.0; sin juegos ni BIOS.

## Novedades 1.22

- **Volumen propio por juego** en ☰ → Volumen: deslizador y silencio
  guardados por juego, sin tocar el volumen del teléfono.
- **Acceso directo en pantalla de inicio** (⋮ → Acceso directo): icono con
  la carátula y entrada directa al juego con su estado automático.
- **Pantalla externa / TV** en ☰: HDMI/USB-C o pantalla inalámbrica del
  sistema (Transmitir/Smart View/Chromecast del teléfono) con Presentation
  API; el teléfono queda como control. No incluye SDK propietario Cast.
- **Carátulas online opcionales**: interruptor en Ajustes, **apagado por
  defecto**; busca en las miniaturas públicas de libretro por nombre y, si
  no encuentra, genera la local. También ⋮ → Buscar carátula online.
- **Estadísticas** en inicio/Ajustes: tiempo total, partidas iniciadas,
  racha de días y juegos más jugados.
- **Turbo configurable** en Ajustes: cualquier botón (A/B/L/R/SELECT/START/
  cruceta) y velocidad de alternancia; migra el turbo A/B anterior.
- **BIOS propio opcional**: importar/quitar `gba_bios.bin`, `gbc_bios.bin`,
  `sgb_bios.bin` o `gb_bios.bin` con tamaño validado, usarlo o no y saltar
  la intro. Nunca se incluye BIOS ni juegos.
- **Proyecto**: borrado `Orange-GBA-v1.0.apk.idsig` del repo y pruebas JVM
  (`tests/SafeLogicTest.java`, 23 comprobaciones) de parches IPS/UPS/BPS,
  escritura `.sav` acotada, checksum Pokémon Gen 3, turbo y racha; corren
  en `build.sh` y en el flujo de `docs/build.yml`. Activar CI sigue
  requiriendo copiarlo a `.github/workflows/build.yml` con permiso
  `workflow`, que el token actual no tiene.
- Sobre la v1.21 universal (arm64/armeabi-v7a/x86_64/x86, Android 7+).
  Núcleo mGBA de Jeffrey Pfau (endrift) acreditado, MPL-2.0.

## Novedades 1.21

- **Controles sin recortes**: al mover o aumentar un botón, su centro se
  limita por el ancho/alto real del botón (antes era 3%-97% fijo y al crecer
  se borraba un lado en el borde). El tamaño también tiene tope por pantalla
  para que el botón completo siempre quepa.
- **Editor en ☰ → Controles**: arrastrar cualquier botón por toda la
  pantalla sin salto al tocarlo, pellizcar sobre un botón para su tamaño
  individual (50%-250%), arrastrar/pellizcar en zona vacía para mover o
  redimensionar **todos**, tamaño general hasta «Muy grande», opacidad
  20%-100%, perfil por juego, perfiles separados vertical/horizontal y
  restablecer esta orientación o todos. Multitouch y menú ☰ se conservan.
- Sobre la v1.20 universal (arm64/armeabi-v7a/x86_64/x86, Android 7+).
  Núcleo mGBA acreditado; sin juegos ni BIOS.

## Novedades 1.20

- **APK universal de arquitecturas**: un solo APK con núcleo y puentes
  nativos para **arm64-v8a** (celulares modernos), **armeabi-v7a**
  (celulares 32 bits), **x86_64** y **x86** (Intel, Chromebook y
  emuladores). Android elige solo la arquitectura del equipo.
- **Android 7.0 en adelante** (antes 8.0): puentes de compatibilidad para
  insets/notch, vibración y audio en Android 7-10, sin perder gestos ni
  barras del sistema en Android 11-15.
- **Gama baja/media/alta**: caché de carátulas e hilos según RAM y núcleos
  reales, limpieza de caché al faltar memoria y librerías alineadas a
  páginas de 16 KB para celulares nuevos.
- **Celular, tablet, plegable y TV**: biblioteca sin orientación bloqueada,
  hardware opcional en el manifiesto (Bluetooth, Wi-Fi, sensores,
  micrófono, táctil y mando no bloquean la instalación), entrada Leanback
  y teclado físico en juego (flechas, Z=A, X=B, A=L, S=R, Enter=Start,
  Shift=Select), además de mando Bluetooth/USB, ratón y stylus táctiles.
- Render por software RGB565: no depende de GPU Mali/Adreno/PowerVR ni de
  drivers OpenGL/Vulkan. En Ajustes → Compatibilidad se ve la arquitectura,
  Android, RAM, pantalla y entradas detectadas en ese equipo.
- Núcleo mGBA acreditado; sin juegos ni BIOS.

## Novedades 1.19

- Inicio claro: tarjeta **Continuar jugando** con el último juego y accesos
  visibles a Recientes, Favoritos, Todos, Escanear, Multijugador y Ajustes.
- Biblioteca mejorada: búsqueda visible en pantalla (nombre, etiqueta,
  colección o sistema, sin importar acentos), filtro por sistema
  GBA/GBC/GB/SGB, etiquetas, colecciones, orden y vista cuadrícula/lista/
  cuadrícula grande con portadas más grandes y columnas adaptativas.
- Cada juego muestra sistema, tiempo jugado, estados guardados (x/10) y si
  tiene partida `.sav`; botón **⋮** visible para opciones sin mantener
  presionado.
- Estado de escaneo visible con progreso, estados vacío con Agregar/Escanear
  y botones de al menos 48 dp. Núcleo mGBA acreditado; sin juegos ni BIOS.

## Núcleo de emulación

El núcleo es **mGBA** (proyecto de Jeffrey Pfau / endrift), usado como núcleo
libretro fijado en el commit `0756cfb071bf1031b60777cfa02efa360a015c32` de
https://github.com/libretro/mgba, bajo licencia **Mozilla Public License 2.0**.
El código fuente del núcleo está disponible en ese repositorio; ver
`docs/LICENCIAS.md`. La interfaz y el puente libretro de Orange GBA son código
propio.

Orange GBA **no incluye juegos**. Agrega tus propios archivos `.gba`, `.gb` o
`.gbc` desde el botón «Agregar ROMs».

## Compilar

Requiere JDK 17, Android NDK y SDK (platform 35 + build-tools 35):

```bash
export JAVA_HOME=/ruta/al/jdk17
export ANDROID_NDK_HOME=/ruta/al/ndk
export ANDROID_HOME=/ruta/al/sdk
./build.sh
```

El script descarga mGBA en el commit fijado, compila el núcleo para
arm64-v8a, armeabi-v7a, x86_64 y x86 (APK universal; `ABIS=` puede limitarlo
para pruebas), compila los puentes y la interfaz, y firma el APK con
la llave del proyecto (secretos `ORANGE_KEYSTORE_BASE64` /
`ORANGE_KEYSTORE_PASSWORD` en GitHub Actions; ver `docs/build.yml`).

## Novedades 1.1

- Rebobinar 5 segundos, velocidad x1/x2/x4/x8, turbo A/B y macros A+B / L+R.
- Botones movibles con posiciones guardadas y soporte de control Bluetooth/USB.
- Importar ROMs desde ZIP, favoritos, recientes y más jugados.
- Filtros Ninguno/Suave/LCD/CRT/Colores vivos, trucos por juego y captura de pantalla.
- Exportar/importar respaldo ZIP de partidas, estados y carátulas.

## Novedades 1.3

- Colecciones por juego con filtro en biblioteca y logros locales (partidas,
  tiempo jugado, favoritos y colecciones).
- Buscar ROMs en una carpeta completa del teléfono (escaneo recursivo con el
  selector del sistema; importa .gba/.gb/.gbc/.sgb y ZIP con ROMs).
- Trucos activables/desactivables uno por uno, grabación corta en GIF,
  marcos decorativos y perfil de controles por juego.
- Modos de rendimiento (Equilibrado / Rendimiento / Ahorro batería) que
  ajustan el rebobinado; compilación del núcleo y del puente con -O3 y
  librerías sin símbolos innecesarios.
- Carátulas automáticas con título del juego.

## Novedades 1.4

- Botones movibles a voluntad (☰ → Mover botones): arrastrar para mover y
  pellizcar con dos dedos para cambiar el tamaño de cada botón; posiciones y
  tamaños guardados (también por juego si el perfil está activado).
- Tres tamaños preferidos en el menú y en Personalizar: Chico, Mediano y
  Grande, además del ajuste fino con deslizador.
- Pantalla del juego: Original, Estirar a pantalla completa o Recortar y
  llenar.
- Relleno de pantalla estilo consola: el espacio sobrante se llena con fondo
  completo (ambiental del juego, consola clásica, neón oscuro, retro gris,
  degradados o arcoíris suave), sin dibujos flotantes.
- Carpeta de ROMs guardada con escaneo automático al iniciar (activable en
  Personalizar) y botón para escanear o cambiar la carpeta.
- Portadas automáticas: se generan y guardan para cada ROM; si en la carpeta
  o ZIP hay una imagen con el mismo nombre que la ROM, se usa como carátula.

## Novedades 1.5

- Relleno estilo Pizza Boy: fondo completo alrededor del juego en vez de
  naranjas flotantes. El estilo «Ambiental del juego» usa la propia escena
  ampliada y oscurecida; también hay consola clásica, neón oscuro, retro
  gris, degradado naranja/azul y arcoíris suave, elegibles en ☰ y en
  Personalizar como «Relleno de pantalla».
- Orientación Horizontal, Vertical (GBA SP) o Automática: en vertical la
  pantalla va arriba con carcasa tipo SP (tapa, bisagra y cuerpo) y los
  controles abajo; posiciones de botones separadas por orientación.


## Crédito

El núcleo de emulación es **mGBA**, creado por **Jeffrey Pfau (endrift)** y
colaboradores; todo el mérito del emulador es suyo. Orange GBA solo aporta la
interfaz, la personalización y el puente libretro, y distribuye el núcleo sin
modificar su autoría, bajo su licencia MPL-2.0 (ver `docs/LICENCIAS.md`).

## Novedades 1.6

- **Multijugador local**: botón «🔗 Multijugador local» en la biblioteca;
  eliges el juego del Jugador 1 y el del Jugador 2 (puede ser el mismo) y se
  abre pantalla dividida horizontal con cable link emulado usando los drivers
  lockstep oficiales de mGBA, tanto para GBA como para GB/GBC. No se puede
  mezclar GBA con GB/GBC.
- Cada mitad tiene cruceta, A/B, L/R, Select y Start táctiles multitáctil;
  con dos mandos Bluetooth/USB el primero controla al Jugador 1 y el segundo
  al Jugador 2. Pausa y reinicio de ambos desde ☰.
- Guardados separados: el Jugador 1 usa su `.sav` normal y el Jugador 2 un
  `.p2.sav`, para usar el mismo juego sin pisarse la partida.
- El modo un jugador sigue usando el núcleo libretro sin cambios; el
  multijugador usa una segunda librería con mGBA nativo estático. Crédito del
  núcleo: mGBA de Jeffrey Pfau (endrift) y colaboradores, MPL-2.0.


## Novedades 1.7

- **Carcasa horizontal personalizable**, como la vertical tipo SP pero para
  jugar acostado: cuerpo completo estilo consola clásica con paneles
  laterales para los controles, bisel de pantalla, agarre, bocina, LED y
  marca propia. Estilos: Consola Orange, Clásica morada, Neón oscuro,
  Retro gris, Cristal azul o Sin carcasa, elegibles en ☰ durante el juego
  y en Personalizar.
- La carcasa se combina con el relleno estilo Pizza Boy (ambiental del
  juego, consola clásica, neón, retro, degradados o arcoíris suave) y con
  los controles movibles, tamaños Chico/Mediano/Grande y estilos de botones.

## Novedades 1.8

- **Guardado de estado automático**: al salir, cerrar el emulador o pasar la
  app a segundo plano se guarda el estado del juego (escritura atómica, sin
  corromper el anterior), y al abrirlo de nuevo se **carga automáticamente**
  para seguir justo donde ibas. Activable/desactivable en ☰ durante el juego
  y en Personalizar; también se puede borrar el estado automático de un
  juego desde ☰. Si el estado no es compatible, el juego arranca normal con
  su partida .sav.
- **Opción de consola para GB y GBC**: automática (según el juego), Game Boy
  original, Game Boy Color, Game Boy Advance o Super Game Boy, elegible en
  ☰ durante el juego (reinicia el juego al cambiar) y en Personalizar. Usa
  la opción `mgba_gb_model` del núcleo mGBA.

- **Multijugador WiFi (dos teléfonos)**: botón «🔗 Multijugador» →
  «📶 WiFi · Crear partida» en un teléfono y «📶 WiFi · Unirse a partida» en
  el otro, ambos en la misma red WiFi. Las partidas se descubren solas en
  la red o se puede escribir la IP del anfitrión. Cada teléfono simula las
  dos instancias mGBA unidas por cable link lockstep y solo intercambia los
  botones por UDP indexados por cuadro, con retardo fijo de ~100 ms, pausa
  coordinada, aviso de desconexión y detección de desincronización por
  checksum de pantalla. La ROM y el guardado del otro jugador se transfieren
  automáticamente; cada quien conserva su propio guardado. Limitaciones:
  misma red WiFi, no se puede mezclar GBA con GB/GBC y los juegos con reloj
  en tiempo real (RTC) pueden desincronizarse con el tiempo.

## Novedades 1.10

- **Multijugador WiFi (dos teléfonos)**: botón «🔗 Multijugador» →
  «📶 WiFi · Crear partida» en un teléfono y «📶 WiFi · Unirse a partida» en
  el otro, ambos en la misma red WiFi. Las partidas se descubren solas en
  la red o se puede escribir la IP del anfitrión. Cada teléfono simula las
  dos instancias mGBA unidas por cable link lockstep y solo intercambia los
  botones por UDP indexados por cuadro, con retardo fijo de ~100 ms, pausa
  coordinada, aviso de desconexión y detección de desincronización por
  checksum de pantalla. La ROM y el guardado del otro jugador se transfieren
  automáticamente; cada quien conserva su propio guardado. Limitaciones:
  misma red WiFi, no se puede mezclar GBA con GB/GBC y los juegos con reloj
  en tiempo real (RTC) pueden desincronizarse con el tiempo.
- Corrección: el puente multijugador ahora se compila con
  `ENABLE_DIRECTORIES`, igual que libmgba, para que el diseño de
  `struct mCore` coincida.

## Novedades 1.11

- **WiFi visible en la biblioteca**: botones grandes «📶 WiFi · Crear partida»
  y «📶 WiFi · Unirse» justo bajo el título, sin abrir ningún menú.
- Las filas de botones de la biblioteca ahora se deslizan horizontalmente,
  para que ninguna opción quede cortada fuera de la pantalla en teléfonos
  angostos.

## Novedades 1.12

- **Pausa real en segundo plano**: al salir de la app el juego y el audio se
  detienen (antes seguían corriendo y gastando batería); el tiempo jugado ya
  no cuenta el tiempo en segundo plano.
- **Guardados a prueba de cierres**: partida .sav, estados y estado automático
  se escriben de forma atómica; importar ROMs/ZIP/respaldos ya no deja
  archivos a medias si algo falla, y el ZIP de una carpeta no pisa ROMs ya
  importadas.
- **Renombrar sin perder nada**: la partida, los estados, la carátula,
  favorito, colección, trucos y tiempo se mueven al nombre nuevo.
- **Super Game Boy sin recorte**: el cuadro 256×224 ya cabe completo; en
  vertical la pantalla respeta la proporción real de GB/GBC/SGB.
- **Rebobinar correcto** en todos los modos de rendimiento (antes en
  Rendimiento/Ahorro rebobinaba más segundos de los anunciados).
- Mover botones pausa el juego; cancelar un submenú ya no deja el juego
  pausado sin aviso; atrás sale del modo mover botones.
- Biblioteca más fluida (caché de carátulas y celdas reutilizadas), mensaje
  claro cuando una vista/colección está vacía, y **Personalizar agrupado**
  en Biblioteca/Controles/Pantalla/Juego/Respaldo con etiquetas que se
  actualizan al elegir.
- Multijugador local y WiFi: cierre ordenado de hilos antes de descargar el
  núcleo, cruceta «hat» de mandos, hash de desincronización muestreado y
  menos asignaciones por cuadro (batería); paquetes WiFi validados por
  remitente y longitud.
- Audio nativo por bloques y fondo ambiental actualizado 1 vez/s.

## Novedades 1.13

- **Buscador en la biblioteca**: botón «🔎 Buscar» junto a «Agregar ROMs»;
  filtra por nombre y se quita tocando el mismo botón (muestra la búsqueda
  activa). Si nada coincide, el mensaje vacío lo explica.
- **Carátulas sin tirones**: se decodifican en segundo plano (antes al
  desplazar la cuadrícula se decodificaba el PNG en el hilo de la pantalla);
  la celda muestra un fondo mientras carga y nunca pone la carátula de otro
  juego al reutilizarse.
- **Audio con menos retardo** en el juego individual: búfer como el del
  multijugador (antes ~250 ms de colchón).
- Correcciones: abrir trucos ya no despausa un juego que estaba pausado;
  reiniciar limpia el rebobinado bajo el mismo candado del núcleo; el fondo
  ambiental no lee el cuadro a mitad de copia; si la ROM ya no existe se
  avisa en vez de cerrar la app.
- Multijugador local y WiFi: un solo aviso a la pantalla por cuadro (antes
  dos en pantalla dividida), cuadro copiado con su tamaño exacto y botones
  SELECT/START de al menos 48 dp con descripción para accesibilidad.

## Novedades 1.14

- **Barras del sistema**: biblioteca y lobby WiFi ya no quedan bajo la barra
  de estado ni la de navegación (targetSdk 35); en juego se usa el controlador
  moderno de barras inmersivas.
- **Biblioteca**: contador de juegos bajo el título, botón «Agregar ROMs»
  también en el estado vacío, posición de desplazamiento conservada al cambiar
  tema/vista/búsqueda y carátulas que llegan a todas las celdas que las esperan.
- **Personalizar** con botones consistentes redondeados de 52 dp; deslizadores
  y campos con descripción/tamaño accesible.
- **Seguridad de guardados**: importar respaldo pide confirmación (reemplaza
  partidas/estados/carátulas del mismo nombre), guardar estado sobre una ranura
  ocupada y reiniciar juego (individual y multijugador) piden confirmación;
  carátula nueva nunca borra la anterior antes de estar segura; imagen de un
  ZIP se decodifica reducida para no agotar memoria.
- **WiFi**: botón «Cancelar y volver» en el lobby, IP manual validada con
  aviso claro, anfitrión que sigue esperando si un intento de conexión falla,
  pausa coordinada en ambos teléfonos al pasar a segundo plano y botones con
  descripción. Multijugador local: render/audio detenidos en pausa/segundo
  plano (batería) y botones soltados al salir.

## Novedades 1.15

- **Multijugador Bluetooth**: 🔗 Multijugador → Bluetooth · Crear/Unirse entre
  teléfonos emparejados, mismo cable link lockstep que WiFi (sin mezclar
  GBA con GB/GBC; RTC puede desincronizarse).
- **Cámara lenta** x0.25/x0.5 además de avance x2/x4/x8 y rebobinar.
- **10 ranuras de estado** con foto y fecha/hora, borrar ranura y respaldo
  automático; exportar/importar **.sav por juego** a carpeta/SD (importar
  conserva copia .bak).
- **Biblioteca**: ordenar por nombre/recientes/más jugados/tiempo/tamaño e
  importar ROMs desde **ZIP, 7z y RAR** (sin contraseña; carátula con el
  mismo nombre dentro del archivo).
- **Trucos con nombre**: `Nombre :: código` GameShark/Action Replay/
  CodeBreaker, activables uno por uno por juego.
- **Sensores reales**: inclinación, giroscopio y luz del teléfono para juegos
  con sensor (WarioWare Twisted, Yoshi Topsy-Turvy, Boktai), sensor solar
  manual/sensor, vibración del cartucho (rumble) y **remapeo de mando**
  Bluetooth/USB desde ☰.
- **Imagen**: filtro Píxel perfecto, paletas Game Boy del núcleo, corrección
  de color GBA/GBC/Auto, LCD ghosting con filtro LCD, marcos/rellenos,
  capturas y GIF.
- **Game Boy Camera**: ☰ → Imagen para Game Boy Camera usa una foto elegida
  como fuente de imagen del cartucho.
- Límites honestos: Game Boy Printer, e-Reader, Lua y RetroAchievements no
  están expuestos por el núcleo libretro usado; el RTC sigue la hora del
  teléfono sin ajuste manual. Logros locales ya existían en la biblioteca.

## Novedades 1.16 (segunda ronda)

- **Segunda ronda visible** en biblioteca (🧩), manteniendo presionado un juego y en el menú ☰ del juego.
- **Etiquetas** por juego con filtro 🏷 en biblioteca; **duplicados exactos** por SHA-256 con borrado de copias repetidas.
- **Parches IPS/UPS/BPS**: aplicar a una ROM crea una ROM nueva «(parcheado)», con validación CRC en UPS/BPS; la original no se toca.
- **Notas/guía offline** por juego con importación .txt, **contador de encuentros** y **temporizador**.
- **Editor de partida .sav** por desplazamiento/valor hex con respaldo fechado antes de escribir.
- **Sincronización**: WebDAV subir/bajar respaldo ZIP (partidas/estados/carátulas/notas), carpeta del sistema para Drive/SMB/SD y compartir respaldo (Sender/otra app).
- **Skins** GBA clásica / SP / Micro / Orange, **shaders** CRT suave, LCD rejilla, scanlines y saturado cine, **escalado entero**, **grabación MP4** corta además de GIF.
- **Gestos**: doble toque arriba pausa/continúa; deslizar hacia arriba guarda rápido. **Perfiles de mando** Estándar/ShanWan Mini/Terios TX3/Xbox/PlayStation.
- **Accesibilidad**: botones grandes, una mano y alto contraste.
- **RetroAchievements**: consulta de perfil con usuario/clave API. Límites honestos en la propia pantalla: link 3-4, Printer/e-Reader/Lua, RTC manual y desbloqueo RA en juego no están en el núcleo libretro usado.


## Novedades 1.18 (corrección rotación y escaneo)

- Al girar el teléfono (orientación automática/sensor) la pantalla del juego
  se recalcula con el tamaño real nuevo: ya no queda diminuta en una esquina
  con el marco vacío. Carcasa SP/clásica y controles siguen la orientación
  real; en horizontal los botones viven en los paneles laterales sin
  encimarse con ↶/☰ ni con el marco (posiciones horizontales viejas se
  restablecen una vez).
- **Escanear sistema**: con «Acceso a todos los archivos» busca ROMs
  `.gba/.gb/.gbc/.sgb` y `.zip/.7z/.rar` en toda la memoria interna y la SD,
  en cualquier carpeta, con carátulas del mismo nombre. Sin ese permiso se
  pueden guardar **varias carpetas** y escanearlas todas; errores de permiso
  o carpeta ilegible se muestran, no se silencian. Botón ↻ Refrescar visible.
  Duplicados por nombre+tamaño se saltan; mismo nombre con otro tamaño se
  importa como copia (2). Originales no se tocan.

## Novedades 1.17 (tercera ronda)

- **Netplay con código de sala** para dos teléfonos (Multijugador → 🌐 o Tercera ronda desde un juego): código `OGB-…` con la IP del anfitrión y puerto UDP fijo 47622. En internet requiere reenviar TCP 47620 + UDP 47622 o usar VPN/Tailscale; sin servidor central no hay matchmaking público.
- **Checklist/guía interactiva offline** por juego, **datos de ROM hack** (base/versión/compatibilidad) y lista de hacks marcados.
- **Editor Pokémon Gen 3 seguro**: valida secciones/checksum de `.sav` de 128 KB y repara checksum con respaldo fechado. No edita equipo/cajas a ciegas.
- **Traductor offline de menús** EN/JA → ES con diccionario local (manual, no OCR automático).
- **Versiones de respaldo**: guardar/restaurar versiones locales (últimas 5); antes de bajar de WebDAV/carpeta se guarda versión local.
- **Rendimiento**: perfil por juego, overlay FPS/frametime, audio de baja latencia.
- **MP4 con audio**: audio del juego y, si lo activas en Tercera ronda, micrófono mezclado (permiso solo al grabar).
- **RetroAchievements**: logros recientes y preferencia hardcore.
- Límites honestos: núcleo mGBA directo completo, Printer/e-Reader/Lua, RTC manual, link 3-4 y desbloqueo RA en juego siguen sin exponerse en el núcleo libretro usado; no se fingen.
