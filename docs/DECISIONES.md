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
