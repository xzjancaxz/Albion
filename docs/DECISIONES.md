# Decisiones del proyecto

Registro de decisiones que no se deducen del código y que no deberían revertirse
sin consultar antes. Se añaden entradas nuevas al final; una entrada antigua solo
se elimina si queda sustituida, y en ese caso se indica cuál la reemplaza.

## 9.4.0 (diciembre 2026)

- **Diseño de Almacén y cabecera de Órdenes**: se conserva el diseño propio de
  esta versión, no el de versiones anteriores. No igualar esas dos pantallas a
  una versión antigua para que coincidan; el resto de pantallas sigue el diseño
  de la 9.4.0.

- **Publicación**: cada versión se publica como actualización normal, con tag
  `vX.Y.Z`. Las ramas y los mensajes no se nombran como «reconstrucción».

- **Coste de compra directa**: el Almacén guarda el precio con el 2,5 %
  (500 → 513), igual que el juego. No es un error de redondeo.

- **Material de referencia**: no se guardan APKs, capturas ni descompilados de
  versiones anteriores en el workspace. Si hace falta comparar con otra versión,
  se pide y se usa la app instalada.

## Datos por servidor (diciembre 2026)

- **Cada servidor tiene su propia base de datos.** América (`west`) conserva
  el archivo actual `albion_trading.db` tal cual: no se renombra, no se migra
  y no se borra. Asia (`east`) y Europa (`europe`) usan archivos propios
  (`albion_trading_east.db` y `albion_trading_europe.db`) que se crean vacíos
  la primera vez. Órdenes, almacén, operaciones, ventas, trades, precios,
  avisos y capturas viven en la base del servidor activo; al volver a un
  servidor anterior reaparece tal y como se dejó.

- **Cambio de servidor con confirmación y recreación.** Desde Ajustes se pide
  confirmación («¿Cambiar de servidor?» / «Cada servidor guarda sus propios
  datos.»). Al confirmar se guarda el servidor, se cierran las conexiones de
  la pantalla y se recrea la misma Activity para que todas las páginas y
  repositorios abran la base del servidor nuevo. No se borran precios ni datos
  de ningún servidor.

- **Copia de seguridad con servidor y confirmación al mezclar.** El JSON
  exportado incluye la clave `server`. Si el respaldo declara un servidor
  distinto del activo, la importación no toca la base: primero avisa con el
  servidor de origen y el activo, y solo importa si el usuario lo confirma
  explícitamente. Los respaldos antiguos sin `server` se importan en el
  servidor activo como hasta ahora.
