# Albion Trading

App Android nativa y local para llevar el negocio de compra/venta en Albion Online: órdenes de
compra, almacén, ventas, precios de Caerleon, catálogo completo del juego y calculadora de
rentabilidad. Sin cuenta, sin nube y sin PC.

**No es** un bot, un escáner de mercado ni una herramienta oficial de Sandbox Interactive.

## Qué hace

- **Órdenes**: compras por objeto, mercado, calidad e impuesto (2,5 % por orden o 0 % directa).
- **Almacén y ventas**: stock, venta directa o por orden, ganancia neta e historial por periodo.
- **Mercado**: precios por ciudad y calidad, con histórico de hasta ~31 días.
- **Catálogo**: 11.236 objetos en las 16 categorías y 78 subcategorías del propio juego, con
  «SIN BM» en lo que no se puede vender en el Mercado Negro.
- **Oportunidades**: objetos que se compran baratos en una ciudad y se venden caros en otra.
- **Calculadora**: coste, impuesto, retorno neto, beneficio, margen, ROI y precio de equilibrio.
- **Precios automáticos**: desde la API pública de AODP, opcional y desactivable en Ajustes.
- **Actividad** (opcional): sesiones con plata, fama, loot, recolección, mobs y kills, a partir de
  la captura de tráfico del juego con PCAPdroid.
- Español e inglés desde Ajustes, sin cambiar el idioma del móvil.

## Requisitos

- Android 8.0 (API 26) o superior.
- Sin cuenta, sin registro, sin root.

## Instalación

1. Descarga el APK de la última [Release](https://github.com/xzjancaxz/Albion/releases/latest):
   `albion-trading-<versión>.apk`.
2. Ábrelo y permite «instalar apps de origen desconocido» cuando Android lo pida.
3. Confirma la instalación.

Se instala **encima** de la versión anterior sin desinstalar y sin perder datos.

Antes de instalar, verifica el sha256; debe coincidir exactamente con el de la Release:

```
sha256sum albion-trading-9.1.1.apk
# cb9be3dad1d67dd66a29b7c6f3dcefda2daa300497f846b7e249eeb3f5049fd9
```

Si no coincide, no lo instales.

## Privacidad

- No se envía ningún dato tuyo a ningún servicio.
- Red solo para los iconos de los objetos y, si activas la sincronización, para los precios
  públicos de AODP.
- Todo se guarda en el teléfono (SQLite y preferencias), fuera de las copias de Android. La copia
  de seguridad es manual: **Ajustes → Exportar/Importar JSON**. Si vienes de la versión 1,
  **Ajustes → Copia de seguridad → Exportar datos de la versión 1** vuelca esas tablas a JSON.
- Permisos: `INTERNET` y `ACCESS_NETWORK_STATE` (iconos y precios), `FOREGROUND_SERVICE` y
  `FOREGROUND_SERVICE_DATA_SYNC` (captura opcional), `POST_NOTIFICATIONS` (avisos),
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (sincronización programada),
  `RECEIVE_BOOT_COMPLETED` (volver a programar la sincronización automática tras reiniciar
  el móvil) y `REQUEST_INSTALL_PACKAGES` (abrir el instalador del sistema para la
  autoactualización; la app comprueba antes el permiso y la firma del APK).

## Limitaciones conocidas

- Sin descripciones de objetos: el catálogo solo trae id, nombre, categoría, tier y encantamiento.
- Los iconos necesitan red la primera vez; después tiran de caché.
- Los precios son de AODP o manuales, no del juego en vivo.
- El histórico de oro llega a ~31 días (límite de la API).
- Importar un JSON sustituye, no fusiona; no hay copia automática.

## Desarrollo

Compilación, pruebas, firma y CI: [docs/DESARROLLO.md](docs/DESARROLLO.md).
Cambios por versión: [CHANGELOG.md](CHANGELOG.md).
