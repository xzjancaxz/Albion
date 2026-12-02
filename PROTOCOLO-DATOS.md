# Protocolo de datos de Albion — referencia para la sección Datos

Documento de trabajo para llevar la sección **Datos** de Albion Trading a lo que hace
AFM Data Client. Todo lo que sigue está sacado del código **público** del proyecto
[AFMDataClientCore](https://github.com/JPCodeCraft/AFMDataClientCore) (C#), leído desde el
código publicado, no desde el APK.

> **Uso privado.** La licencia de ese proyecto prohíbe el uso comercial y cualquier
> distribución de pago; exige que todo derivado publicado siga siendo abierto, lleve la
> licencia y enlace al repositorio original. Aquí se usa como referencia de protocolo para
> una app personal que no se distribuye. Si algún día se publica, hay que cumplir esas tres
> condiciones o no publicar.

## 1. Cómo está partido AFM (y por qué importa)

El propio README del core lo dice:

> *"Shared protocol and upload implementation for the Avalonia desktop client and MAUI mobile
> client. [...] Sessions, encounters, party relationships, correlations, and database
> persistence belong to the host; the shared parser does not aggregate activity or infer
> rewards."*

Es decir, hay dos capas:

| Capa | Qué hace | ¿Público? |
|---|---|---|
| **Core** (`AFMDataClientCore`) | Decodifica Photon 18 y convierte cada evento/respuesta en un objeto con campos tipados | **Sí** |
| **Host** (desktop `AlbionDataAvalonia`) | Agrupa esos objetos en sesiones, calcula totales y los pinta | **Sí** |
| **Host móvil** (`AFMDataClientMaui`) | Lo mismo para Android | **No** (404: el repo no es público) |

Lo que hay que portar a Java es de las dos primeras capas. La tercera solo aporta la
disposición de la interfaz, que ya tenemos en la app del móvil para mirarla.

El APK instalado (`com.afm.dataclientmobile` 0.16.0) es .NET MAUI: 113 bibliotecas
`libaot-*.dll.so` con los ensamblados AOT y un `classes.dex` de 8,9 MB que es solo el
arranque de Mono. Sus ensamblados propios son `AFMDataClient.Core`, `AFMDataClientMaui` y
`Serilog` — o sea, el core que sí es público.

## 2. Inventario de paquetes

Nombres de archivo = eventos y respuestas que el core sabe interpretar.

- **69 eventos**: `UpdateFame`, `TakeSilver`, `PartySilverGained`, `HarvestFinished`,
  `Died`, `KilledPlayer`, `KnockedDown`, `NewLoot`, `OtherGrabbedLoot`, `NewMob`,
  `NewLootChest`, `LootChestOpened`, `UpdateLootChest`, `NewCharacter`, `NewBuilding`,
  `NewRandomDungeonExit`, `NewSimpleItem`, `NewEquipmentItem`, `InventoryPutItem`,
  `InventoryDeleteItem`, `InventoryState`, `HealthUpdate(s)`, `InCombatStateUpdate`,
  `Leave`, `MistsLandmark`, `PremiumChanged`, `Fame`/`Achievement*`, `Party*`,
  `FarmableObjectInfo`, `FarmBuildingInfo`, `BoostFarmable`, `CraftingFocusUpdate`,
  `FestivitiesUpdate`, `GoldPriceUpload`, `MarketUpload`…
- **20 respuestas**: `JoinResponse`, `AuctionGetOffers`, `AuctionGetRequests`,
  `AuctionGetItemAverageStats`, `AuctionGetGoldAverageStats`, `FarmingActionResponse`,
  `FishingFinishResponse`, `GetIslandInfos`, `ReadMail`, `ChangeCluster`, …

## 2.1 Códigos numéricos (de `EventCodes.cs` / `OperationCodes.cs`, públicos)

| Código | Evento | Para qué |
|---:|---|---|
| 1 | `Leave` | una entidad sale de tu vista; NO delimita sesión (§4.2) |
| 29 | `NewCharacter` | personaje y zona (**tu parser ya lo usa**) |
| 45 | `NewBuilding` | edificios de isla/granja |
| 61 | `HarvestFinished` | recolección |
| 62 | `TakeSilver` | plata |
| 82 | `UpdateFame` | fama |
| 98 | `NewLoot` | botín |
| 123 | `NewMob` | mobs |
| 152 | `AchievementProgressInfo` | progreso |
| 163 | `KilledPlayer` | kills |
| 164 | `Died` | muertes |
| 165 | `KnockedDown` | derribos |
| 230–237 | `Party*` | party |
| 266 | `RewardGranted` | recompensas |
| 277 | `InCombatStateUpdate` | en combate |
| 278 | `OtherGrabbedLoot` | botín de otros |
| 286 | `PremiumChanged` | premium |
| 291 | `JournalGotFull` | diario lleno |
| 392–394 | `NewLootChest` / `UpdateLootChest` / `LootChestOpened` | cofres |
| 465 | `EstimatedMarketValueUpdate` | valor estimado |

El enum completo tiene **711 códigos**; estos son los que usa la Actividad de AFM.

## 3. Claves de parámetro (verificadas leyendo los constructores)

Estas son las que alimentan las cifras que hoy están aparcadas:

### `UpdateFame` — fama
| Clave | Uso |
|---|---|
| 0 | object id del actor |
| 5, 8 | factores de bonus |
| 12 | fama extra comprada con *Quick Learn* (punto fijo) — **es fama de personaje**, se suma una vez |
| 13 | clave 12 × nº de nodos del destiny board acreditados (1 madera, 2 ciertas kills, 3 con escudo+lanza) |
| 14 | plata cobrada por ese bonus (punto fijo) |
| 17 | (usada por el parser) |

### `TakeSilver` — plata
| Campo | Escala |
|---|---|
| `GrossRaw` / `ClusterTaxRaw` / `GuildTaxRaw` / `AlliancePenaltyRaw` / `NetRaw` | **÷ 10000** |
| `TimeStamp` | clave 1 |

`SilverGained = NetRaw / 10000`. Los impuestos de zona, guild y alianza van por separado.

### `HarvestFinished` — recolección
| Clave | Uso |
|---|---|
| 0 | object id del jugador |
| 3 | object id del recurso |
| 4 | **item id** (el recurso recogido) |
| 5 | unidades estándar |
| 6 | bonus de recolección |
| 7 | bonus premium |
| 9 / 10 | drops extra: lista de ids y lista de cantidades (p. ej. `T4_SKILLBOOK_GATHER_WOOD`) |

`TotalQuantity` es la suma utilizable; si `ItemId` o la cantidad no son válidos, el evento no cuenta.

### `Died` — muertes
`VictimObjectId`, `VictimName`, `VictimGuild`, `KillerObjectId`, `KillerName`, `KillerGuild`,
y **clave 17 = muerte letal** (las muertes de arena la omiten: no son letales).

### `KilledPlayer` — kills
Claves 0..3 (actor y objetivo).

### `OtherGrabbedLoot` / `NewLoot` — botín
`ObjectId`, `SourceName`, y en `OtherGrabbedLoot` además `PlayerName`, `IsSilver`, `ItemId`,
`Amount`/`RawAmount`. Sirve para el botín que recoge otro (fiesta/party) y para marcar qué se
perdió.

## 4. Qué le falta a Albion Trading

`CONTEXTO_PROYECTO.txt` §11 dice que las cifras de Actividad están aparcadas porque *"en móvil
esos eventos no llegan en claro (solo Leave/Move y el mercado)"*.

**Esa conclusión es dudosa**: AFM Data Client funciona en Android con los mismos eventos. O el
parser de la app los está descartando, o la captura que se hizo no los contenía.

Antes de escribir una línea de agregación hay que comprobarlo, y ahora es fácil: el registro
tiene nivel **Depuración** (implementado en 8.1.2), que escribe `op=…` por mensaje, y
`PcapStream` ya cuenta los eventos por código (`eventCounts`).

## 4.1 Primera medición real (2026-11-20)

Volcado de 3.360.498 bytes capturado desde el móvil. Con el enmarcado corregido
(ver más abajo) el parser lo decodifica **entero**:

| Métrica | Antes del arreglo | Después |
|---|---:|---:|
| Paquetes leídos | 0 | **16.920** |
| Ofertas de mercado | 0 | **371** |
| Eventos | ninguno | `1:5087, 3:12045` |

`1 = Leave`, `3 = Move`. Es decir: **solo llegaron esos dos**, que es justo lo que
decía el contexto del proyecto ("solo Leave/Move y el mercado"). La explicación es
que la captura se hizo en ciudad/mercado: en ciudad el tráfico es movimiento de
entidades y subastas; la fama, la recolección y las muertes ocurren **fuera**.

Conclusión: hay que repetir la captura **en mundo abierto** (matar, recolectar) para
ver los códigos 61, 62, 82, 98, 123, 163, 164.

### El fallo que impedía decodificar

PCAPdroid 2.0.2 con exportador UDP **no manda la cabecera global de 24 bytes**: el
flujo empieza directamente por el primer registro (16 bytes de cabecera + paquete),
y la capa de enlace es **IP directo** (sin Ethernet). El parser exigía el magic
`0xa1b2c3d4` y descartaba los 20 bloques con "magic inválido".

Arreglado en 8.1.3: si el flujo no trae cabecera global pero el primer registro es
coherente (`incl_len == orig_len`, tamaño razonable), se acepta y el tipo de enlace
se deduce del primer paquete. Cubierto por `PcapFramingTest`.

## 4.2 Segunda medición (captura de 5,9 MB) y estado del código

La captura de las 22:41 (25.048 paquetes) trae **cabecera pcap normal** y enlace
101 (IP directo): confirma que el formato varía entre capturas y que el arreglo
tiene que aceptar los dos casos, como hace ya.

Resultado: `eventos = 1:12909, 3:43109` — otra vez solo `Leave` y `Move`.

### Conclusión de diseño: `Leave` no delimita sesiones

12.909 `Leave` en una sola sesión no es "cambié de zona": es **cada entidad que
sale de tu vista**. Para abrir y cerrar sesiones hay que usar el cambio de zona
(`ChangeCluster`, que el parser ya detecta por la operación 41), no `Leave`.

### Lo que ya está implementado (8.1.4)

- `data/activity/ActivitySession`: acumuladores de plata, fama, recolección,
  botín, mobs, kills y muertes.
- `data/activity/ActivityEvents`: traduce los eventos 61, 62, 82, 98, 123, 163,
  164 y 278 con las fórmulas de AFM (plata = bruto − impuestos; fama =
  (zona + premium + bolsa) × (1 + bonus), en escala 1/10000).
- `PcapStream` alimenta la sesión con cada evento decodificado y la expone con
  `activity()`.
- `CaptureService` escribe un resumen `Actividad: plata=… fama=… recogido=…` al
  detener la captura.
- Pruebas: `ActivityEventsTest` (58 comprobaciones) y `PcapFramingTest`.

### Lo que falta

1. **Confirmar con tráfico real de mundo abierto**: las claves están tomadas del
   código de AFM y cubiertas por pruebas, pero ningún evento de actividad ha
   llegado todavía a un paquete real.
2. **Persistencia**: guardar la sesión en SQLite al cerrarla (hoy solo se
   registra en el log).
3. **Nombre de los objetos recolectados**: el paquete trae el id numérico del
   juego, no `T4_WOOD`; hace falta la tabla de correspondencia.
4. **Pantalla Actividad**: enlazar las tarjetas y el historial a la sesión.

## 5. Plan por fases

1. **Comprobar qué llega** (antes de programar nada): activar Depuración, capturar 5 minutos
   en Albion haciendo cosas distintas (matar, recoger, abrir cofre), y leer del registro qué
   `op=` y qué códigos de evento aparecen. Sin esto, todo lo demás es a ciegas.
2. **Modelo de sesión**: `ActivitySession` con inicio/fin, zona, y acumuladores (plata, fama,
   botín, recolección, mobs, kills, muertes). Persistencia en SQLite al cerrar sesión.
3. **Traducir los eventos** que la fase 1 confirme a objetos Java equivalentes a los del core.
4. **Pantalla Actividad**: tarjetas y lista de sesiones recientes (la pantalla ya existe; hay
   que darle datos).
5. **Granja y pesca** (`FarmingActionResponse`, `FishingFinishResponse`, `BoostFarmable`,
   `FarmableObjectInfo`): es el bloque `Farming/` del core, con sus 8 ficheros.
