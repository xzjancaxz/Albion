# Changelog

Formato basado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/), versiones semánticas.

> **Historial reiniciado en 9.0.0.** La serie 9 empieza aquí y no conserva el historial
> anterior. Las entradas se cuentan desde la versión siguiente a la 9.0.0.

## [9.4.2] - 2026-12-05

Menús, hojas y ajustes finos sobre la 9.4.1.

### Añadido
- **Menús desplegables anclados** con un diseño único: campo resaltado, opciones con
  explicación, sin marcas de selección y sin cortes (abren enteros o con scroll).
- **Hojas inferiores** para Editar operación y Nueva orden, ajustadas a su contenido.
- **Operaciones**: chips de dos líneas con contador, auto-scroll, calendario y rangos
  **1D / 7D / 31D** que filtran cifras y lista.
- **Datos por servidor**: cada servidor guarda lo suyo; América conserva su base y
  cambiar de servidor pide confirmación.
- **Aviso de actualización** en Inicio, con recuadro junto al contador de días; el
  diálogo y las novedades están rediseñados.

### Corregido
- Los importes de Operaciones ya no se recortan.
- Los desplegables no dejan filas a medias y se cierran al cambiar de página.

Pruebas: 1973 comprobaciones automáticas.

## [9.4.1] - 2026-12-04

Diálogos y hojas con el diseño de la maqueta.

### Añadido
- **Modificar orden** con pasos (±), atajos de precio y resumen en vivo de total y tasa.
- **Recibir unidades** con máximo visible, pasos y atajos 1/3/todo.
- **Vender, Poner en venta y Mover a ciudad** como hojas inferiores, con ficha del objeto,
  pasos, atajos y desglose de impuesto/ganancia o tasa/recibo.
- **Editar compras y ventas manuales** a pantalla completa; el stock se ajusta al guardar.
- **Fecha de inicio** con calendario Material, avisos de precio con condición y atajos, y
  clave API con ayuda y validación.
- **Progreso** real en la sincronización de precios y barra mientras la captura graba.
- Confirmaciones destructivas unificadas, con casilla en «Borrar todos los datos».

### Cambiado
- Los menús de mercado pasan a hojas sin buscador y sin Mercado Negro (está en Caerleon).
- Los avisos de éxito son snackbars oscuros, no toasts.
- Segmentados Compras/Ventas y 1D/7D/31D.

Pruebas: 1737 comprobaciones automáticas.

## [9.4.0] - 2026-12-03

Operaciones: el historial del mercado en una sola página.

### Añadido
- **Página Operaciones** en Inicio con historial por día, filtros y métricas del día (gastado,
  ingresos, impuestos y pérdidas).
- **Órdenes de compra** con estado, llenadas parciales y libro de cargos (publicación y
  modificaciones).
- **Órdenes de venta desde el Almacén** con ventas parciales y devolución de lo no vendido al
  cancelar.
- **Compras directas** con ciudad de compra y de almacenamiento; **ventas** con ciudad y
  modalidad.
- La captura puede registrar las operaciones del mercado (interruptor en Ajustes del cliente):
  los correos suman unidades a la orden que corresponde, cierran o cancelan.
- Copia de seguridad de las tablas nuevas (`sell_orders`, `fees`) y del ciclo de vida de las
  órdenes.

### Cambiado
- El Almacén ya no lleva su propio historial de ventas: enlaza con Operaciones.
- «Vender» en el Almacén es solo venta directa; publicar una orden de venta tiene su propio
  botón y su tasa.
- La página Órdenes separa **Compras** y **Ventas** con chips.
- Datos pierde la pestaña Trades: su contenido vive en Operaciones.

### Corregido
- El 2,5 % de una venta por orden se paga al publicar, no al vender.
- La tasa se redondea al sol más cercano, como el juego.

Pruebas: 1267 comprobaciones automáticas.

## [9.3.2] - 2026-12-02

Sincronización de precios más rápida, completa y con reintento real.

### Cambiado
- La descarga de precios pide los ocho mercados en la misma petición (`locations`
  separadas por comas): el catálogo entero pasa de ~904 a ~113 peticiones y de ~12 min
  a ~1-2 min.
- La actualización automática horaria ya no repasa una porción rotatoria de 600+120 por
  mercado (que tardaba ~19 h en dar la vuelta): cada hora recorre todo el catálogo con esa
  misma pasada multi-mercado.

### Corregido
- El reintento automático ya no se lanza a ciegas contra el cooldown de 60 s de AODP:
  espera a que expire y continúa; el reintento de lotes fallidos usa esperas crecientes.
- Una pasada incompleta (fallos, cooldown o cruce con otra) se reanuda sola en 15 minutos,
  también la automática.
- Se puede cancelar una descarga en curso: el botón pasa a «Detener» conservando lo ya
  guardado, y se limpia el aviso de progreso.
- La sincronización automática y la manual no pueden correr a la vez (candado global), que
  era una causa del HTTP 429.
- Los objetos de los que AODP no devuelve precio se marcan como consultados y no se
  vuelven a pedir en cada pasada.
- Los avisos distinguen fallidos, pendientes y «AODP pidió esperar; se reintentará».

### Notas
- 784 comprobaciones automáticas.

## [9.3.1] - 2026-12-02

Arreglos de la auditoría completa (ronda 5) y de la revisión en el móvil.

### Corregido
- Auditoría ronda 5: 60 de los 61 hallazgos corregidos o justificados con evidencia
  (9 altos, 25 medios y 27 bajos); el detalle por área está en la sección 9.3.0.
  Queda pendiente de decisión A-01 (validación del cliente de captura).
- Corona de premium gris cuando la cuenta no es premium: el valor heredado se corrige
  una vez y el impuesto de venta pasa al 8 % sin premium.
- Órdenes sin línea separadora entre tarjetas.
- Almacén: el historial de ventas usa tarjetas como Existencias, sin contorno exterior,
  con el nombre del objeto a dos líneas y tier/calidad/cantidad debajo; las existencias
  ya no parpadean al volver a la pantalla.
- Selector de mercado de «Nuevo trade» como lista modal: se ve entero y no tapa el
  formulario.
- Histórico de precio fijo en 31 días, sin botones 1D/7D/30D.
- Panel exterior en Calculadora, Catálogo y Nueva orden.

### Notas
- 784 comprobaciones automáticas.

## [9.3.0] - 2026-12-02

Migración a Material 3 oficial y diseño adaptativo.

### Cambiado
- Compilación y pruebas 100% Gradle (`:app:gateCompile`, `:app:gateCompileTests`,
  `:app:gateTest`); `compile.sh` y `test.sh` son envoltorios. Se mantienen los 0 avisos.
- Material Components 1.14.0 + AppCompat 1.8.0: tema `Theme.Material3.Dark.NoActionBar`,
  roles de color M3 y `AppCompatActivity`.
- Pantallas migradas a `MaterialCardView`, `MaterialButton`, `MaterialSwitch`,
  `ChipGroup`/`Chip`, `BottomNavigationView` y `MaterialAlertDialogBuilder`
  (Inicio, shell, Ajustes, Órdenes, Almacén, Mercado, Catálogo, Datos, Nueva orden,
  Calculadora y diálogo de fecha).
- Los botones destructivos usan `errorContainer`/`onErrorContainer`.
- Actividad: cabecera de estado y título en la misma fila, y separación uniforme de Loot/Mobs/Sesiones.
- Diálogos de Actividad, Ajustes del cliente y Trades a Material 3, con contraste correcto.
- Trades: formulario "Nuevo trade" con campos Material, selector de mercado y tipo tonal.
- Teclado: la barra inferior se oculta mientras se escribe, sin colapsar la pantalla.
- Cajón: las entradas de Datos navegan en el pager normal, no abren una actividad aparte.
- Ajustes: Acerca de y caché como acciones M3; "Borrar caché de iconos" centrado y rojo.
- Resumen: al detener la captura, tráfico y servidor dejan de mostrarse en verde.
- Diálogos de Captura/Precios con superficie oscura y tarjetas grises (roles M3).
- Catálogo suelto: botón atrás con flecha.
- Captura: consentimiento de PCAPdroid vía resultado, para que recuerde el permiso permanente.
- Nuevo: pantalla de bienvenida de primera instalación, de una sola página, con idioma primero (cambia al momento), permisos y explicación del swipe. No aparece al actualizar.
- Nuevo: corona de premium junto al personaje (color/gris), sin fondo.
- Panel exterior común en todas las pantallas del pager (Inicio, Datos y Ajustes), con las páginas transparentes para que se vea el panel.
- Almacén: Historial de ventas vuelve a ser tarjeta gris; Trades: estado vacío dentro de tarjeta gris.
- Captura: sesión y cada actualización de precios en tarjetas individuales.
- Notificaciones antiguas: se traducen los títulos y las palabras conocidas al cambiar de idioma.
- Tutorial, Registro y Fallos con el mismo panel exterior.
- Almacén: el historial y su pie "Sin ventas" usan el fondo del panel, con contorno redondeado.


- Nuevo: onboarding de una sola página con selector de idioma primero (cambio inmediato), permisos y consejos de swipe; solo instalación nueva.
- Datos: se quita el panel exterior; las tarjetas van sobre el fondo como en Inicio.
- Diálogos de Captura/Precios: tarjetas internas más oscuras, acordes al resto.

- Cajón lateral y pantallas de Ayuda (Tutorial, Registro, Fallos y Autopruebas) revisados: cabecera con icono, filas M3, diálogos Material y contraste corregido.
- Adaptativo: tamaños de ventana (600/840dp), contenido centrado a 960dp, cuatro KPI en
  una fila y Ajustes en dos columnas en pantallas anchas; Mercado y Catálogo pasan a dos
  paneles (filtros + resultados) en ventanas expandidas.

### Corregido
- Cajón y panel de notificaciones ya no se montan sobre la barra de estado; el cajón estrena cabecera con icono y filas M3.
- Ajustes: interruptores al tamaño correcto, "Caché de iconos" con aspecto de acción y superficie exterior sin el gris anidado.
- Almacén: chips de periodo y "Día" con los roles M3; Catálogo: chip "Mano principal" sin cortes y recuadros de datos sin tinte verdoso.
- Inicio/Órdenes/Almacén/Mercado/Catálogo/Calculadora/Nueva orden: se quita el panel exterior; las tarjetas van sobre el fondo como en Datos.
- Nueva orden y Calculadora: botón de volver integrado en la barra superior y notas (total/impuesto) con superficie M3.
- Actividad: las tarjetas de loot y mobs ya no quedan como bloques enormes sin separación.
- Catálogo: la X de cerrar flota arriba a la derecha sin dejar una franja vacía; el diálogo de ficha técnica respira mejor.
- Captura: se acepta el flujo de PCAPdroid cuando Android oculta el UID en /proc/net/tcp (validando la cabecera PCAP) y la pantalla pasa a "Capturando" al conectar; antes se rechazaba y parecía que no arrancaba.
- Importar copia: el tope de 8 MB impedía leer el respaldo del usuario (>10 MB); ahora admite hasta 64 MB.
- Diálogos de Captura/Precios y de Mercado usan Material 3, con cierre legible.

### Corregido en la auditoría completa (ronda 5)

61 hallazgos revisados (0 críticos, 9 altos, 25 medios, 27 bajos): 60 corregidos o
justificados con evidencia y 1 pendiente de decisión (ver Notas).

- Copia de seguridad: exportar ya no puede producir un JSON que la propia app no restaure
  (calidades y cantidades se sanean al exportar); al importar se recalcula el precio con
  impuesto en vez de aceptarlo del archivo; una fecha de precio ausente ya no se marca como
  recién sincronizada; guardar un precio es un upsert atómico; "Borrar todos los datos"
  conserva el histórico de precios, como ya prometía el diálogo.
- Un repositorio cerrado ya no se reabre en silencio: las tareas que quedaron encoladas
  fallan y no dejan conexiones sin dueño.
- Ficha de objeto: el catálogo y los datos del objeto no se parsean en el hilo principal; si
  aún no están cargados se muestra la ficha sin datos en vez de congelar la pantalla.
- Fechas de cotización con zona horaria: se aplica el desfase en vez de recortarlo; los
  poderes del objeto conservan su nivel cuando un valor viene ilegible; los stats se
  reimportan si faltaban al crear la base.
- Captura: la notificación y su canal se traducen al idioma de la app, y el servicio atiende
  el límite de 6 h de los servicios `dataSync` de Android 15.
- Sincronización automática: sus avisos usan el idioma de la app.
- Oportunidades, campana y lista de avisos muestran el nombre del objeto en el idioma activo.
- Actualizaciones: el aviso no se da por descartado hasta que arranca el instalador; una
  release sin APK abre su página en el navegador; sin permiso de instalación no queda un APK
  huérfano en la caché.
- Diálogos de precio, venta, orden, fecha y ficha del catálogo: ya no se recortan en
  horizontal (contenido desplazable).
- Mercado, Catálogo y Órdenes: con la ventana baja la lista de resultados deja de quedar a
  0dp y la página se desplaza; los filtros del catálogo se recuerdan al reabrir el selector;
  "Sincronizar objeto" refresca la oferta más barata también con el filtro en "Todos"; el
  histórico y el favorito ya no se pisan al cambiar de ciudad o de rango.
- Almacén: el pie del historial se repinta al cambiar de página (antes "›" se quedaba
  bloqueado); en horizontal las dos listas ya no desaparecen.
- Navegación: Atrás no cae en el separador interno; el ancho legible se aplica de verdad en
  pantallas anchas; al rotar se recalculan los paneles adaptativos; el cajón se cierra al
  abrir otra pantalla; los calendarios se cierran con la vista.
- Resumen y Actividad dejan de repintar páginas ocultas y se refrescan al volver.
- Build: `gradle.sh debug` ya no pisa el APK release ni lo firma con la clave de release; el
  release local se llama `...-release.apk`; `sign_apk.sh` no deja `.idsig` huérfanos.
- Pruebas y documentación: el test del manifiesto valida también el `<provider>`; la
  verificación de assets detecta IDs desalineados; los tests del día de operación, del mapa y
  del selector dejan de ser tautológicos; la guía de desarrollo y el protocolo de datos se
  actualizan.

### Ajustes de la revisión en el móvil

- Cuenta premium: por defecto «sin premium»; la corona junto al personaje sale gris si la
  cuenta no tiene premium y a color cuando lo tiene (Ajustes o captura). El valor heredado
  de versiones anteriores se corrige una vez y el impuesto de venta pasa al 8 % sin premium.
- Órdenes: sin línea separadora entre tarjetas (ni bajo el título).
- Calculadora, Catálogo y Nueva orden: llevan el mismo panel exterior redondeado que el
  resto de pantallas.
- Almacén: las ventas del historial van en tarjeta, como las existencias, sin el borde
  exterior que rodeaba el bloque. El nombre del objeto ocupa hasta dos líneas y el
  tier/calidad/cantidad y la fecha van debajo, para que no se corte la información.
- Selector de mercado de «Nuevo trade»: ahora es una lista modal («Mercado») que se ve
  entera; antes el desplegable se abría encima del formulario, tapaba el título y se cortaba.
  Los demás desplegables, si no caben en el hueco, se desplazan dentro de él en vez de
  salirse de la ventana.
- Histórico de precio: sin botones 1D/7D/30D; siempre los últimos 31 días.

### Notas
- Verificado en móvil y con pantalla simulada de tablet (2400x3200): dos columnas y dos
  paneles funcionan; el tamaño de pantalla se restauró con `wm size reset`.
- 784 comprobaciones automáticas.
- Auditoría ronda 5: queda pendiente de decisión A-01 (la validación del cliente del puerto
  de captura acepta el flujo por cabecera PCAP cuando Android oculta el UID del par). El
  rechazo estricto ya se probó y dejaba la captura sin arrancar (ver entrada de 9.3.0); una
  solución real exige un handshake propio o una API privilegiada.

## [9.2.1] - 2026-12-01

### Corregido
- El CI instala `platforms;android-36` y `build-tools;36.0.0` (antes solo la 34, y la
  compilación contra API 36 fallaba al publicar). `sign_apk.sh` y la verificación de `gradle.sh`
  resuelven el `apksigner` más nuevo instalado.
- Un comentario javadoc duplicado en la Calculadora rompía la puerta de 0 avisos con el JDK 17
  del CI (no con el JDK 21 del dispositivo).

Sin cambios funcionales respecto a 9.2.0.

## [9.2.0] - 2026-12-01

Modernización completa: la app compila y apunta a Android 16 y usa la API de resultados actual.

### Cambiado
- `compileSdk` y `targetSdk` 36 (Android 16), build-tools 36.0.0. `minSdk` sigue en 26.
- AndroidX actualizada: core 1.18.0, activity 1.13.0, fragment 1.9.1, recyclerview 1.4.0, con las
  dependencias transitivas al día en `libs/` (una sola versión de cada jar).
- Copias de seguridad (exportar/importar JSON) y selector de objetos de Nueva orden y Calculadora
  pasan a **Activity Result API**; se retiran `startActivityForResult`/`onActivityResult`.
- Predictive back activado (`enableOnBackInvokedCallback`) sobre el `OnBackPressedDispatcher`.
- Dibujo **borde a borde** explícito (Android 15/16 lo imponen con targetSdk 35+): los insets de
  barras y del teclado se aplican como relleno de la vista raíz; barras transparentes.

### Notas
- El control de PCAPdroid ya no espera resultado: lanza el mismo intent desde la Activity.
- Batería: 764 comprobaciones automáticas (antes 747).

## [9.1.1] - 2026-11-30

### Corregido
- El selector de categorías del Catálogo (y los de Mercado, Órdenes y Almacén) se abría
  vacío: el panel se medía antes de que llegaran las categorías y se quedaba con el alto de
  la cabecera. Ahora se vuelve a medir tras cada pintado, con el mismo tope y la misma
  colocación respecto al campo.

## [9.1.0] - 2026-11-30

Reparación de la auditoría ronda 4 (30 hallazgos).

### Añadido
- Ajustes → Copia de seguridad: **Exportar datos de la versión 1**. La migración 1→2 conservaba
  las tablas antiguas como `*_v1` pero nada las leía; ahora se vuelcan íntegras (todas sus
  columnas) a un JSON en el directorio de la app, con un aviso único.

### Corregido
- La fama premium usa el premium ya conocido por la sesión cuando UpdateFame no trae la clave 5.
- La copia de seguridad se lee dentro de una transacción (corte coherente de las nueve colecciones).
- Cerrar la conexión SQLite ya no falla lecturas en otros hilos: conteo de lectores y cierre aplazado.
- El resumen de importación cuenta trades y capturas.
- El instalador del APK vuelve a resolverse en Android 14 (visibilidad de paquetes) y, si no hay
  instalador del sistema, se avisa con su propio mensaje.
- El servicio de captura no se rearma sin intent, protege `startForeground` y usa START_NOT_STICKY.
- Ofertas y cartas capturadas se guardan sobre una copia y solo se confirman al escribir: un fallo
  ya no pierde el resto de la cola.
- El vigilante de captura limita los reinicios automáticos (3, persistidos) y no reinicia con el
  receptor vivo y cliente aceptado.
- Escrituras de Trades y del diálogo de aviso protegidas: el fallo se registra y no se repinta una
  UI desincronizada.
- Los iconos ya no retienen la fila ni su Activity (WeakReference + `isAttachedToWindow`).

### Cambiado
- Una sola fuente de versión: entorno → tag `vX.Y.Z` → `app/build.gradle` (`build.sh` deja de
  fijar 9.0.0). El comentario del linaje de firma dice la verdad (una clave, sin `--lineage`).
- `compile.sh` compara los avisos sin la deprecación conocida con `WARNINGS_MAX`.
- `test.sh --reuse` valida la frescura de `out/` por fecha, no solo por existencia.
- Batería de pruebas: 738 comprobaciones (antes 665), con casos nuevos para v1, lector/cierre,
  anidamiento de Protocol18, códigos 252/253, botín, fechas de cartas y catálogo.

## [9.0.0] - 2026-11-30

Primera versión estable de la serie 9: base nueva del proyecto.
