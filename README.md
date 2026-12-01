# Albion Trading 9.0.0

App Android nativa y local para seguir el negocio de compra/venta en Albion Online: órdenes de compra, almacén, ventas, precios de Caerleon y cuatro cifras de negocio. Incluye el catálogo completo del juego (11.400 líneas, 11.236 objetos visibles) organizado en las **16 categorías reales** y **78 subcategorías** que usa el propio juego (Armas → Espada, Arco…; Peto → Túnica de tela, Armadura de placas…). Sin cuenta, sin nube y sin PC. Comprueba sola si hay una versión nueva en GitHub Releases y avisa con un recuadro.

**No es** un bot, un escáner de mercado ni una herramienta oficial de Sandbox Interactive.

## Categorías y Mercado Negro

- El catálogo sale del dump oficial de la comunidad (`ao-bin-dumps`), con las categorías y subcategorías del propio juego, no inventadas.
- El Mercado Negro de Caerleon **solo compra equipo**: armas, armaduras, cascos, botas, complementos, capas y bolsas. No compra recursos, consumibles, muebles, monturas, artefactos ni objetos de apariencia.
- La app marca con "SIN BM" los objetos que no se pueden vender allí, tanto en el almacén como en el selector.

## Mercado y calculadora

- **Mercado**: elige entre Black Market y las seis ciudades; cada objeto guarda su precio por calidad. En el Mercado Negro solo aparecen objetos vendibles allí.
- **Calculadora**: coste con impuesto, retorno neto, beneficio, margen, ROI y precio de equilibrio, con los precios guardados como atajo.
- **Catálogo**: pestaña con el árbol de la tienda (16 categorías y 78 subcategorías con contadores), lista de objetos por subcategoría y descarga de precios de esa subcategoría entera desde AODP.
- **Precios automáticos** (se puede desactivar en Ajustes): la app lee la API pública de AODP; no envía datos tuyos. el botón "Actualizar precios" tira de la API pública de Albion Online Data Project (AODP) y rellena los precios del mercado y calidad activos; al añadir un objeto ya trae su precio actual.

## Secciones

La barra inferior tiene seis pestañas: **Inicio, Órdenes, Almacén, Mercado, Catálogo y Datos**.
El bloque **Datos** (Principal, Actividad, Trades, Uploads y Ajustes del cliente) se abre desde
el cajón lateral; la pestaña Datos se marca mientras estás dentro.

- **Oportunidades**: lista los objetos que se compran baratos en un sitio y se venden más caros
  en otro, con el impuesto y el beneficio ya calculados.
- **Actividad**: sesiones de juego con plata, fama, loot, recolección, mobs, kills y muertes.
  Las cifras salen de la captura (hacen falta PCAPdroid y tráfico del juego); si no llegan
  eventos se enseña «—», no ceros.

## Idioma

Español e inglés desde **Ajustes → Idioma**; no hay que cambiar el idioma del móvil.

Los nombres de los objetos usan las **traducciones oficiales del juego**: el dump incluye los 11.400 nombres en español, uno por objeto del catálogo.

## Requisitos

- Android 8.0 (API 26) o superior; targetSdk 34.
- Sin cuenta, sin registro, sin root.
- Red solo para iconos (la primera vez) y para los precios de AODP si activas la sincronización. Nada de datos tuyos sale del móvil.

## Instalación

**APK: `dist/albion-trading-<versión>-gradle.apk`** (Gradle + R8). Va firmado **v2 + v3** con la
clave única del proyecto: se instala **encima** de la versión anterior sin desinstalar y sin perder
datos (API 26 o superior).

> **El APK del camino manual ya no se genera** (2026-11-22). Desde que la app usa AndroidX, esa
> cadena no puede producir un artefacto que funcione: le falta `androidx/recyclerview/R$attr` —los
> recursos de los AAR los fusiona Gradle— y la app se cierra al inflar la primera lista. `build.sh`
> ahora se niega a continuar y remite a `gradle.sh`; `compile.sh` y `test.sh` siguen sirviendo.

> La revisión de calidad del 2026-11-22 (229 hallazgos) está cerrada en la 8.16.0: el detalle está
> en `CHANGELOG.md` y en el informe de la revisión. Lo importante: el Almacén volvió a pintar sus
> filas, el precio dejó de mezclarse entre calidades, el parser Photon ya no puede tumbar la app y
> la clave de firma salió del repositorio.

Si tienes Shizuku o root activo, el agente puede instalarla (`pm install -r`); si no, la instalas tú desde el gestor de archivos.

1. Copia el APK al teléfono y ábrelo desde el gestor de archivos.
2. Android pedirá permitir «instalar apps de origen desconocido» para esa app; concédelo y vuelve a abrir el APK.
3. Confirma la instalación.

Antes de instalar, verifica el sha256 del APK descargado; debe coincidir exactamente:

```
sha256sum albion-trading-9.0.0.apk
# 8caa0b5d02c3e68c66867a9573427cfab50023398c385b3a4e1c48308cd424f5
```

Si no coincide, no lo instales.

## Primer uso (5 pasos)

1. **Ajustes → Premium.** Viene activado (impuesto de venta 4 %). Desactívalo si tu cuenta no es premium (8 %). En Inicio o Ajustes fija también la fecha de inicio para el contador de días.
2. **Nueva orden.** Elige objeto en el selector (búsqueda por nombre o id), mercado, impuesto de compra (2,5 % por orden o 0 % directa), calidad, precio y cantidad. Los botones x1…x100k ajustan el paso.
3. **Recibe.** En Órdenes, toca una orden y pulsa «Recibir»; las unidades pasan al almacén. Al recibir todo, la orden se borra.
4. **Vende.** En Almacén, toca un lote: unidades, tipo (directa, sin recargo / por orden, +2,5 %) y precio. Se registra la venta con su ganancia neta y el historial se filtra por Todos/1d/7d/30d.
5. **Precios.** Elige objeto y calidad y ajusta el precio de Caerleon; cada cambio queda en el historial. Ese precio alimenta la «Ganancia Est.» de Inicio y Almacén.

## Permisos

- `INTERNET` y `ACCESS_NETWORK_STATE`: iconos desde `render.albiononline.com/v1/item/<id>.png` y precios públicos de AODP (solo si la sincronización está activada). Se descargan fuera del hilo principal, con tiempo máximo de 8 s de conexión y 10 s de lectura, y los iconos se cachean en disco en `cacheDir/icons/`.
- `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC`: mantienen viva la captura opcional de datos con PCAPdroid.
- `POST_NOTIFICATIONS`: avisos y progreso de la sincronización (Android 13+).
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: para que la sincronización automática programada se dispare con fiabilidad.

No se envía ningún dato tuyo a ningún servicio.

## Dónde se guardan los datos

- SQLite `albion_trading.db` (interno de la app): tablas `orders`, `stock`, `sales`, `prices`, `price_log` y catálogo `items`.
- `SharedPreferences` `albion_trading_prefs`: `premium` y `start_date`.
- Iconos en la caché interna (`icons/`), regenerable.

`allowBackup="false"`: estos datos no entran en las copias de Android. No hay nube ni sincronización. La copia es manual: **Ajustes → Exportar/Importar JSON** (formato 2; importar reemplaza las colecciones presentes en una sola transacción). Desinstalar borra todo, incluido ajustes.

## Limitaciones conocidas

- **Sin descripciones de objetos**: los dumps solo traen id, nombre, categoría, tier y encantamiento.
- **Iconos**: requieren red la primera vez que se pinta cada objeto; después tiran de caché.
- **Sin copia automática**: el JSON se exporta a mano y no se puede programar. La importación sustituye, no fusiona.
- **El formulario no sobrevive a la muerte del proceso**; la rotación está cubierta con `configChanges` y con el estado guardado de Precios, Calculadora y del selector SAF de Ajustes.
- **Importación por IA no implementada**: no hay pegado de JSON ni lectura automática de capturas.
- **Los precios son de AODP, no del juego en vivo**: se descargan de la API pública (o se meten a mano). La ganancia estimada usa el último precio de Caerleon guardado; un lote sin precio no suma.
- **El histórico de oro llega a ~31 días**: la API devuelve un punto por hora y no guarda más, así que no hay rangos de 90 días ni de un año.
- **Los tests no cubren la interfaz**: `bash test.sh` comprueba el protocolo Photon, los cálculos, el catálogo, la escala tipográfica, los idiomas, el registro de cambios y el manifiesto; las pantallas se siguen verificando a mano en el móvil.

## Cómo recompilar

```
bash gradle.sh         # APK firmado en dist/  ← el único que sirve para instalar
bash test.sh           # compila y ejecuta las 665 comprobaciones
bash build.sh          # compile.sh + test.sh + APK delegado en gradle.sh
```

Cadena manual sin Gradle, en tres scripts:

- `compile.sh` — `aapt` (recursos + `R.java`) y `javac`. La Fase 2 dejó **0 avisos**; si aparece cualquiera, la compilación falla (`WARNINGS_MAX=0`).
- `build.sh` — `compile.sh` → `test.sh` → `gradle.sh` (APK firmado). Si las pruebas fallan, no se firma nada.
- `test.sh` — compila `tests/` contra `out/` y las ejecuta en la JVM. Sin JUnit ni emulador.

Requiere `$HOME/android.jar`, OpenJDK 21 y `aapt`; el APK y la firma los resuelve `gradle.sh`. Versión y versionCode salen de `build.sh` (y `gradle.sh` los copia a `app/build.gradle` antes de compilar, así que no hay que tocarlos en dos sitios). `dist/` ya no se vacía en cada compilación: los APK de versiones anteriores se conservan.

- `libs/` es el classpath del camino manual (`compile.sh`/`test.sh`): AndroidX, ahora RecyclerView + `fragment` 1.8.5 + `activity` 1.8.2 y sus dependencias. El APK no se genera aquí: desde que hay AndroidX lo produce `gradle.sh`, que fusiona los recursos de los AAR; `build.sh` delega en él y por eso ya no hay paso manual de `d8`.

- **Firma con una sola clave.** Todos los APK publicados hasta la 8.47.0 llevan un único firmante:
  la rotación v3 nunca llegó a aplicarse. Desde la 9.0.0 se firma igual, con `keystore.jks`, así que
  las actualizaciones se instalan encima sin desinstalar y sin perder datos.
  - `keystore.jks` y las contraseñas (`.kspass`, `.keypass`) no están versionados.
  - `sign_apk.sh` es el único punto de firma: lo comparten `gradle.sh` y el workflow de CI, de modo
    que el APK publicado por un tag es el mismo que produce la compilación local.
  - En CI bastan `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` y `KEY_PASSWORD`.
- `assets/items.txt` es el catálogo: `item_id|nombre|categoría|subcategoría|tier|encantamiento|mercadonegro` (7 campos), una línea por objeto (11.400 líneas → **11.236 objetos en pantalla**: las 164 filas `SKIN_` son variantes cosméticas y `Db.importItems` las descarta a propósito). Se importa a `items` en el primer arranque si la tabla está vacía; va dentro del APK, así que un cambio exige recompilar. El formato y los recuentos los vigila `bash test.sh`.
